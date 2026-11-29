/*
 * Copyright 2012-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.springframework.samples.petclinic.owner.application;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.Scenario;
import org.springframework.samples.petclinic.owner.VisitBooked;
import org.springframework.samples.petclinic.owner.domain.Owner;
import org.springframework.samples.petclinic.owner.domain.OwnerRepository;
import org.springframework.samples.petclinic.owner.domain.Pet;
import org.springframework.samples.petclinic.owner.domain.Visit;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.*;

import static org.assertj.core.api.BDDAssertions.then;

/**
 * Integration tests for the {@code owner} module using {@link ApplicationModuleTest}.
 * <p>
 * Unlike {@code @SpringBootTest}, only the {@code owner} module is bootstrapped. Startup
 * logs should contain: <pre>
 *   Bootstrapping @ApplicationModuleTest for owner in mode STANDALONE
 *   Re-configuring auto-configuration and entity scan packages to: owner.internal
 * </pre>
 */
@ApplicationModuleTest
class VisitSchedulerTests {

	@Autowired
	OwnerRepository owners;

	@Autowired
	VisitScheduler visitScheduler;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Test
	void bookVisitShouldPublishVisitBookedEvent(Scenario scenario) {
		// Given
		Owner owner = owners.findById(1).orElseThrow();
		Pet pet = owner.getPets().iterator().next();
		Visit visit = new Visit();
		visit.setDescription("Annual checkup");

		// When / Then
		scenario.stimulate(() -> visitScheduler.bookVisit(owner, pet.getId(), visit))
			.andWaitForEventOfType(VisitBooked.class)
			.matching(event -> event.petId() == pet.getId())
			.toArriveAndVerify(event -> then(event.petId()).isEqualTo(pet.getId()));
	}

	@Test
	void shouldUpdateOwnerContactInformation() {

		Owner owner = owners.findById(1).orElseThrow();

		owner.setTelephone("9999999999");
		owners.saveAndFlush(owner);

		Owner updatedOwner = owners.findById(1).orElseThrow();

		then(updatedOwner.getTelephone()).isEqualTo("9999999999");
	}

	@Test
	void shouldPreserveOwnerUpdateWhenBookingVisit() {

		Owner owner = owners.findById(1).orElseThrow();
		Pet pet = owner.getPets().iterator().next();

		Visit visit = new Visit();
		visit.setDescription("Concurrent scenario check");

		String newTelephone = "9999999999";

		owner.setTelephone(newTelephone);
		owners.saveAndFlush(owner);

		visitScheduler.bookVisit(owner, pet.getId(), visit);

		Owner updatedOwner = owners.findById(owner.getId()).orElseThrow();

		then(updatedOwner.getTelephone()).isEqualTo(newTelephone);

		Pet updatedPet = updatedOwner.getPet(pet.getId());
		then(updatedPet).isNotNull();
		then(updatedPet.getVisits())
			.anyMatch(existingVisit -> "Concurrent scenario check".equals(existingVisit.getDescription()));
	}

	@Test
	void shouldPreserveOwnerUpdateDuringConcurrentVisitBooking() throws Exception {

		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);

		ExecutorService executor = Executors.newFixedThreadPool(2);

		try {
			Future<?> ownerUpdate = executor.submit(() -> {

				Owner owner = owners.findById(1).orElseThrow();

				ready.countDown();
				start.await();

				owner.setTelephone("9999999999");
				owners.saveAndFlush(owner);

				return null;
			});

			Future<?> visitBooking = executor.submit(() -> {

				Owner owner = owners.findById(1).orElseThrow();
				Pet pet = owner.getPets().iterator().next();

				Visit visit = new Visit();
				visit.setDescription("Concurrent visit");

				ready.countDown();
				start.await();

				visitScheduler.bookVisit(owner, pet.getId(), visit);

				return null;
			});

			ready.await();
			start.countDown();

			ownerUpdate.get();
			visitBooking.get();

			Owner finalOwner = owners.findById(1).orElseThrow();

			then(finalOwner.getTelephone()).isEqualTo("9999999999");

			then(finalOwner.getPets()
				.stream()
				.flatMap(pet -> pet.getVisits().stream())
				.anyMatch(visit -> "Concurrent visit".equals(visit.getDescription()))).isTrue();
		}
		finally {
			executor.shutdown();
		}
	}

	@Test
	void shouldHandleConcurrentOwnerUpdateAndVisitBooking() throws Exception {

		TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);

		ExecutorService executor = Executors.newFixedThreadPool(2);

		Future<?> ownerUpdate = executor.submit(() -> {

			transactionTemplate.executeWithoutResult(status -> {

				Owner owner = owners.findById(1).orElseThrow();

				ready.countDown();

				try {
					start.await();
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new RuntimeException(e);
				}

				owner.setTelephone("9999999999");
				owners.saveAndFlush(owner);
			});
		});

		Future<?> visitBooking = executor.submit(() -> {

			transactionTemplate.executeWithoutResult(status -> {

				Owner owner = owners.findById(1).orElseThrow();
				Pet pet = owner.getPets().iterator().next();

				Visit visit = new Visit();
				visit.setDescription("Concurrent transaction visit");

				ready.countDown();

				try {
					start.await();
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new RuntimeException(e);
				}

				visitScheduler.bookVisit(owner, pet.getId(), visit);
			});
		});

		ready.await();
		start.countDown();

		ownerUpdate.get();
		visitBooking.get();

		Owner finalOwner = owners.findById(1).orElseThrow();

		then(finalOwner.getTelephone()).isEqualTo("9999999999");

		boolean visitExists = finalOwner.getPets()
			.stream()
			.flatMap(pet -> pet.getVisits().stream())
			.anyMatch(visit -> "Concurrent transaction visit".equals(visit.getDescription()));

		then(visitExists).isTrue();

		executor.shutdown();
	}

	@Test
	void shouldPreserveOwnerUpdateUnderRepeatedConcurrentVisitLoad() throws Exception {

		TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

		for (int i = 0; i < 20; i++) {

			int iteration = i;

			CountDownLatch ready = new CountDownLatch(2);
			CountDownLatch start = new CountDownLatch(1);

			ExecutorService executor = Executors.newFixedThreadPool(2);

			String telephone = "999999" + String.format("%04d", i);

			try {
				Future<?> ownerUpdate = executor.submit(() -> {

					transactionTemplate.executeWithoutResult(status -> {

						Owner owner = owners.findById(1).orElseThrow();

						ready.countDown();

						try {
							start.await();
						}
						catch (InterruptedException e) {
							Thread.currentThread().interrupt();
							throw new RuntimeException(e);
						}

						owner.setTelephone(telephone);
						owners.saveAndFlush(owner);
					});
				});

				Future<?> visitBooking = executor.submit(() -> {

					transactionTemplate.executeWithoutResult(status -> {

						Owner owner = owners.findById(1).orElseThrow();
						Pet pet = owner.getPets().iterator().next();

						Visit visit = new Visit();
						visit.setDescription("Load test visit " + iteration);

						ready.countDown();

						try {
							start.await();
						}
						catch (InterruptedException e) {
							Thread.currentThread().interrupt();
							throw new RuntimeException(e);
						}

						visitScheduler.bookVisit(owner, pet.getId(), visit);
					});
				});

				ready.await();
				start.countDown();

				ownerUpdate.get();
				visitBooking.get();

				Owner finalOwner = owners.findById(1).orElseThrow();

				then(finalOwner.getTelephone()).isEqualTo(telephone);
			}
			finally {
				executor.shutdown();
			}
		}
	}

	@Test
	void shouldDetectLostUpdateWithControlledCommitOrder() throws Exception {

		TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

		CountDownLatch bothLoaded = new CountDownLatch(2);
		CountDownLatch ownerCommitted = new CountDownLatch(1);

		ExecutorService executor = Executors.newFixedThreadPool(2);

		Future<?> ownerUpdate = executor.submit(() -> {

			transactionTemplate.executeWithoutResult(status -> {

				Owner owner = owners.findById(1).orElseThrow();

				bothLoaded.countDown();

				try {
					bothLoaded.await();
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new RuntimeException(e);
				}

				owner.setTelephone("8888888888");
				owners.saveAndFlush(owner);
			});

			ownerCommitted.countDown();
		});

		Future<?> visitBooking = executor.submit(() -> {

			transactionTemplate.executeWithoutResult(status -> {

				Owner owner = owners.findById(1).orElseThrow();
				Pet pet = owner.getPets().iterator().next();

				Visit visit = new Visit();
				visit.setDescription("Controlled stale visit");

				bothLoaded.countDown();

				try {
					bothLoaded.await();

					ownerCommitted.await();
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new RuntimeException(e);
				}

				owner.addVisit(pet.getId(), visit);
				owners.flush();
			});
		});

		try {
			ownerUpdate.get();
			visitBooking.get();

			Owner finalOwner = owners.findById(1).orElseThrow();

			then(finalOwner.getTelephone()).isEqualTo("8888888888");

			boolean visitExists = finalOwner.getPets()
				.stream()
				.flatMap(pet -> pet.getVisits().stream())
				.anyMatch(visit -> "Controlled stale visit".equals(visit.getDescription()));

			then(visitExists).isTrue();
		}
		finally {
			executor.shutdown();
		}

	}

	@Test
	void shouldPreserveVisitWhenUpdatingManagedOwnerFields() throws Exception {
		TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

		CountDownLatch bothLoaded = new CountDownLatch(2);
		CountDownLatch visitCommitted = new CountDownLatch(1);

		ExecutorService executor = Executors.newFixedThreadPool(2);

		long ownerCountBefore = owners.count();

		Future<?> ownerUpdate = executor.submit(() -> {

			transactionTemplate.executeWithoutResult(status -> {

				Owner formOwner = new Owner();
				formOwner.setId(1);
				formOwner.setFirstName("George");
				formOwner.setLastName("Franklin");
				formOwner.setAddress("110 W. Liberty St.");
				formOwner.setCity("Madison");
				formOwner.setTelephone("6666666666");

				bothLoaded.countDown();

				try {
					bothLoaded.await();
					visitCommitted.await();
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new RuntimeException(e);
				}

				Owner existingOwner = owners.findById(1).orElseThrow();

				existingOwner.setFirstName(formOwner.getFirstName());
				existingOwner.setLastName(formOwner.getLastName());
				existingOwner.setAddress(formOwner.getAddress());
				existingOwner.setCity(formOwner.getCity());
				existingOwner.setTelephone(formOwner.getTelephone());

				owners.saveAndFlush(existingOwner);
			});
		});

		Future<?> visitBooking = executor.submit(() -> {

			transactionTemplate.executeWithoutResult(status -> {

				Owner owner = owners.findById(1).orElseThrow();
				Pet pet = owner.getPets().iterator().next();

				Visit visit = new Visit();
				visit.setDescription("Safe owner update concurrent visit");

				bothLoaded.countDown();

				try {
					bothLoaded.await();
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new RuntimeException(e);
				}

				owner.addVisit(pet.getId(), visit);
				owners.flush();
			});

			visitCommitted.countDown();
		});

		try {
			ownerUpdate.get();
			visitBooking.get();

			Owner finalOwner = owners.findById(1).orElseThrow();

			then(finalOwner.getTelephone()).isEqualTo("6666666666");

			boolean visitExists = finalOwner.getPets()
				.stream()
				.flatMap(pet -> pet.getVisits().stream())
				.anyMatch(visit -> "Safe owner update concurrent visit".equals(visit.getDescription()));

			then(visitExists).isTrue();

			long ownerCountAfter = owners.count();

			then(ownerCountAfter).isEqualTo(ownerCountBefore);
		}
		finally {
			executor.shutdown();
		}
	}

}
