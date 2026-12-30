---
name: sync-canonical
description: >-
  Synchronize the spring-petclinic-modulith repository with the official canonical
  spring-projects/spring-petclinic repository. Make sure to use this skill whenever the
  user asks to sync or merge changes from the original/canonical/upstream Spring PetClinic
  repository, align with upstream PetClinic commits, upgrade Spring Boot (and Spring
  Modulith) by pulling from canonical/main, or resolve conflicts between canonical
  PetClinic and this Spring Modulith fork.
---

# Synchronize with Canonical Spring PetClinic (`sync-canonical`)

This skill guides you through synchronizing `spring-petclinic-modulith` with the official [spring-projects/spring-petclinic](https://github.com/spring-projects/spring-petclinic) repository (`canonical`) while preserving its Spring Modulith architecture, module boundaries, event-driven visit booking flow, native runtime hints, database extensions, translations, and module tests.

## Context & Goal

`spring-petclinic-modulith` structures the canonical Spring PetClinic application into **three loosely coupled Spring Modulith application modules** (`owner`, `vet`, and `system`) with no shared `model/` package. Cross-module interaction happens exclusively through Spring application events (`VisitBooked` and `DayHasPassed`) backed by the JDBC Event Publication Registry.

Because this repository shares Git history with `canonical/main`, use a **real Git merge** (`git merge --no-commit --no-ff`) rather than rebasing or squashing. The merge commit records the exact synchronization point so future merges remain clean.

---

## Step-by-Step Workflow

### 1. Prepare Remotes and Synchronization Branch

1. Verify the Git remotes and default `gh` repository (`origin` -> `spring-petclinic/spring-petclinic-modulith`, `canonical` -> `spring-projects/spring-petclinic`):
   ```bash
   git remote -v
   gh repo set-default --view
   ```
   If `canonical` is missing, add it; if `gh` has no default repository, set it:
   ```bash
   git remote add canonical git@github.com:spring-projects/spring-petclinic.git
   gh repo set-default spring-petclinic/spring-petclinic-modulith
   ```
2. Fetch the latest commits from both remotes:
   ```bash
   git fetch --multiple origin canonical
   ```
3. Inspect what changed in `canonical/main` since the last synchronization (you can also run `gh repo sync` on `main` when local `main` can fast-forward):
   ```bash
   git log --oneline origin/main..canonical/main
   git diff --stat origin/main...canonical/main
   ```
   If `origin/main..canonical/main` is empty, the repository is already up to date — report it and stop.
   When reviewing incoming commits, watch specifically for:
   - **Spring Boot version upgrades** (Spring Modulith tracks Spring Boot minor lines: `2.0.x` -> Boot `4.0.x`, `2.1.x` -> Boot `4.1.x`, `2.2.x` -> Boot `4.2.x`)
   - **Edits to `model/` (`BaseEntity`, `NamedEntity`, `Person`)** — those classes are inlined into `owner/domain/` and `vet/internal/`
   - **Edits to `PetClinicRuntimeHints`** — split into three module registrars in `META-INF/spring/aot.factories`
   - **New tests in flat canonical packages** (`owner/`, `vet/`, `system/`) or root integration tests importing flat packages (`owner.Owner`, `vet.VetRepository`)
   - **New tests in `ClinicServiceTests` using `EntityUtils`** — `service/EntityUtils.java` is deleted in this fork
   - **i18n additions** — new language files need `nextVisit`, and new keys in `messages.properties` must also be added to `messages_fr.properties`
4. Create or switch to a dedicated synchronization branch from `origin/main` (using `--no-track` so `git push` cannot accidentally target `origin/main`):
   ```bash
   git checkout --no-track -b feature/sync-spring-boot-<version> origin/main
   ```
   *(Or use/create `feature/sync-canonical` if not tied to a specific Spring Boot release.)*

---

### 2. Merge `canonical/main` Without Auto-Committing

Run a no-commit merge so you can review both conflicted and auto-merged files before committing:
```bash
git merge canonical/main --no-commit --no-ff
```

Do not inspect only conflict markers — also inspect all newly added, renamed, or cleanly merged files:
```bash
git status -s
git diff --name-status HEAD...canonical/main
git diff HEAD...canonical/main -- src/main/java/org/springframework/samples/petclinic/model/
```

**Why inspect `model/` and non-conflicted files explicitly?**
- **Git rename heuristics**: Because `model/BaseEntity.java`, `model/NamedEntity.java`, and `model/Person.java` were deleted and inlined, Git may silently auto-merge a `NamedEntity` edit into a single entity (e.g., `vet/internal/Specialty.java`) while missing the other inlined entities (`Pet`, `PetType`, `Owner`, `Vet`). Checking the canonical diff on `model/` ensures every change is propagated to all affected entities.
- **Stale flat-package imports**: Newly added canonical tests land cleanly without conflicts but import canonical's flat packages. Run this audit command after resolving conflicts — every match must be either `owner.VisitBooked` or fixed:
  ```bash
  git grep -nE "org\.springframework\.samples\.petclinic\.(model\.|owner\.(Owner|Pet|Visit)|vet\.(Vet|Specialty)|system\.(Welcome|Crash|Web|Cache))" src/
  ```

---

### 3. Canonical-to-Modulith Package & File Mapping

Use this mapping when porting changes or relocating newly added files from `canonical/main`:

| Canonical (`spring-projects/spring-petclinic`) | Modulith (`spring-petclinic-modulith`) |
| --- | --- |
| `model/BaseEntity.java`, `model/NamedEntity.java`, `model/Person.java` | **Deleted / inlined** into `owner/domain/{Owner,Pet,PetType,Visit}.java` and `vet/internal/{Vet,Specialty}.java` |
| `owner/{Owner,Pet,PetType,Visit,OwnerRepository,PetTypeRepository}.java` | `owner/domain/` |
| `owner/{OwnerController,PetController,VisitController,PetTypeFormatter,PetValidator}.java` | `owner/ui/` |
| `vet/{Vet,Specialty,Vets,VetRepository,VetController}.java` | `vet/internal/` |
| `system/{CacheConfiguration,CrashController,WebConfiguration,WelcomeController}.java` | `system/internal/` |
| `PetClinicRuntimeHints.java` | Split across `system/internal/SystemRuntimeHints.java`, `owner/domain/OwnerRuntimeHints.java`, `vet/internal/VetRuntimeHints.java` (registered in `META-INF/spring/aot.factories`) |
| `test/.../owner/*ControllerTests.java`, `PetTypeFormatterTests`, `PetValidatorTests`, `model/ValidatorTests.java` | `test/.../owner/ui/` |
| `test/.../owner/OwnerTests.java` (and other domain unit tests) | `test/.../owner/domain/` |
| `test/.../service/ClinicServiceTests.java` | `test/.../owner/domain/ClinicServiceTests.java` (owner/pet/visit) + `test/.../vet/internal/VetRepositoryTests.java` (vets); `service/EntityUtils.java` stays deleted |
| `test/.../system/*Tests.java` | `test/.../system/internal/` |
| `test/.../vet/*Tests.java` | `test/.../vet/internal/` |

---

### 4. Resolve Conflicts & Preserve Spring Modulith Invariants

Adopt canonical upgrades, bug fixes, validations, UI/i18n updates, and tests while strictly preserving the following Modulith invariants:

#### A. Maven (`pom.xml`) & Gradle (`build.gradle`) — Both Maintained
- **Spring Boot & Spring Modulith Alignment**: Adopt canonical's `spring-boot-starter-parent` / Boot plugin version and build plugin versions (`checkstyle`, `jacoco`, `libsass`, `spring-format`, `nohttp`, `native`, `cyclonedx`, webjars). Whenever Spring Boot upgrades a minor version, check Maven Central (`https://repo1.maven.org/maven2/org/springframework/modulith/spring-modulith-bom/maven-metadata.xml`) for the matching `spring-modulith-bom` release (`2.0.x` -> Boot `4.0`, `2.1.x` -> Boot `4.1`, `2.2.x` -> Boot `4.2`) and update both `<spring-modulith.version>` in `pom.xml` and `ext.springModulithVersion` in `build.gradle`.
- **BOM & Dependencies**: Keep `org.springframework.modulith:spring-modulith-bom` in `<dependencyManagement>` / `dependencyManagement` and preserve all Spring Modulith dependencies in **both** `pom.xml` and `build.gradle`:
  - Compile / `implementation`: `spring-modulith-api`, `spring-modulith-events-api`, `spring-modulith-moments`, `spring-modulith-starter-jdbc`
  - Runtime / `runtimeOnly`: `spring-modulith-actuator`, `spring-modulith-runtime`
  - Test / `testImplementation`: `spring-modulith-starter-test`, `spring-modulith-docs` (and `spring-modulith-junit` in Gradle)
- **Adopt Canonical Dependency Cleanups**: When canonical drops obsolete properties or dependencies (e.g., removing `webjarsLocatorLiteVersion` once managed by Spring Boot, removing `javax.cache:cache-api` when switching to Caffeine properties, or changing `spring-boot-starter-actuator` to `runtimeOnly`), adopt those cleanups in both `pom.xml` and `build.gradle` so no dangling property references remain.
- **Gradle AOT Formatting/Checkstyle Tasks**: Keep `checkstyleAot*`, `checkFormatAot*`, and `formatAot*` disabled (and `gradle.startParameter.excludedTaskNames`) consistent with `build.gradle`.

#### B. Module Boundaries & Inlined Entities
- **`PetClinicApplication.java`**: Keep `@Modulithic(systemName = "PetClinic")`.
- **Module Declarations**: Preserve `@ApplicationModule` in `owner/package-info.java`, `system/package-info.java`, and `@ApplicationModule(allowedDependencies = { "owner" })` in `vet/package-info.java`.
- **No Shared `model/` Package**: Never keep `src/main/java/.../model/*.java` (`git rm -f` on modify/delete conflicts). Whenever canonical adds validation annotations (`@Size`, `@Column(length = ...)`, `@NotBlank`, etc.) or methods to `BaseEntity`, `NamedEntity`, or `Person`, apply them to every corresponding inlined entity in `owner/domain/` (`Owner`, `Pet`, `PetType`, `Visit`) and `vet/internal/` (`Vet`, `Specialty`).
- **Encapsulation**: Preserve package-private visibility for internal controllers, services, and components in `owner/application`, `owner/ui`, `vet/internal`, and `system/internal`. Never introduce direct cross-module bean or entity references (`vet` may only import `org.springframework.samples.petclinic.owner.VisitBooked`).

#### C. Event-Driven Visit Booking, Vet Assignment & Runtime Hints
- **Owner Public Event & Scheduler**: Preserve `owner/VisitBooked.java` (`record VisitBooked(int visitId, int petId, LocalDate date)`) and `owner/application/VisitScheduler.java` (`@Transactional`, saves via `OwnerRepository` and publishes `VisitBooked` via `ApplicationEventPublisher`).
- **`owner/ui/VisitController.java`**: Keep delegation to `visitScheduler.bookVisit(owner, petId, visit)` in `processNewVisitForm(...)` rather than calling `owners.save(owner)` directly, while adopting any canonical validation, `@InitBinder` allowed fields, `@ModelAttribute`, redirect, or flash-message improvements.
- **`vet/internal/` Event Handling & UI**: Preserve `VetEventListener` (`@ApplicationModuleListener` on `VisitBooked`, `@EventListener` on `DayHasPassed`), `VetRoster`, `VisitAssignment`, and `VisitAssignmentRepository`. In `VetController`, keep `VisitAssignmentRepository` injection and the `nextVisitByVetId` model attribute alongside any canonical pagination or cleanup improvements.
- **Split Native Runtime Hints**: Keep `PetClinicRuntimeHints.java` deleted and preserve `src/main/resources/META-INF/spring/aot.factories`.
  - Keep **resource hints** (`db/*`, `db/*/*`, `messages/*`, `mysql-default-conf`) and **framework/Thymeleaf reflection hints** (`Temporals`, `Strings`, `Numbers`) in `system/internal/SystemRuntimeHints.java`, removing any cross-module entity imports (`model.*`, `vet.*`) that canonical puts in `PetClinicRuntimeHints`.
  - Propagate any **Spring Framework `RuntimeHints` API migrations** from canonical (such as replacing deprecated `hints.serialization().registerType(...)` with `hints.reflection().registerType(..., typeHint -> typeHint.withJavaSerialization(true))`) into both `OwnerRuntimeHints` and `VetRuntimeHints` as well.

#### D. Configuration, Database Schemas & Seed Data
- **`src/main/resources/application.properties`**: Preserve `management.endpoints.web.exposure.include=*` (exposes `/actuator/modulith`) and the Spring Modulith event settings:
  - `spring.modulith.events.jdbc.schema-initialization.enabled=true`
  - `spring.modulith.events.completion-mode=DELETE`
  - `spring.modulith.events.republish-outstanding-events-on-restart=true`
- **Database Schemas (`src/main/resources/db/{h2,mysql,postgres}/schema.sql`)**: Preserve the `visit_assignments` table in all three scripts while adopting canonical schema fixes, constraints, or indexes.
- **Seed Data (`src/main/resources/db/{h2,mysql,postgres}/data.sql`)**: Preserve the three future sample visits (IDs 5, 6, 7) and all `visit_assignments` rows across H2, MySQL, and PostgreSQL. Watch for canonical validation rules on visit dates and verify the seed data remains valid.

#### E. UI, Static Assets, Internationalization & Documentation
- **`templates/fragments/layout.html` & `spring-modulith.svg`**: Preserve `<img ... spring-modulith.svg ...>` next to `spring-logo.svg` in the footer and keep `src/main/resources/static/resources/images/spring-modulith.svg`.
- **`templates/vets/vetList.html`**: Preserve the `<th th:text="#{nextVisit}">Next Visit</th>` column and `<td th:text="${nextVisitByVetId[vet.id] ?: '-'}"></td>`.
- **Two-Way i18n Synchronization (`src/main/resources/messages/messages*.properties`)**:
  1. **Modulith key -> new canonical languages**: Preserve `nextVisit` in `messages.properties` and every `messages_<lang>.properties` (except `messages_en.properties`, which stays empty for fallback). For any new language file added by `canonical/main` (e.g., `messages_hi.properties`, `messages_ja.properties`), translate and add `nextVisit` matching that file's encoding style (`\uXXXX` escapes vs UTF-8) and terminology (matching `visitDate` / `addVisit`).
  2. **New canonical keys -> `messages_fr.properties`**: This fork includes `messages_fr.properties`. Whenever `canonical/main` adds new keys to `messages.properties` (e.g., `typeMismatch.visitDate`), translate and add those keys to `messages_fr.properties` as well (unless `canonical/main` itself adds `messages_fr.properties`). Otherwise `I18nPropertiesSyncTest` will fail.
- **SCSS / CSS**: Preserve the `.logo-modulith` rule in `src/main/scss/petclinic.scss` and verify it survives Bootstrap upgrades in `src/main/resources/static/resources/css/petclinic.css`. If `src/main/scss/` changes, recompile CSS with `./mvnw package -P css -DskipTests` rather than hand-merging `petclinic.css`, and keep `.gitattributes` marking `petclinic.css` as `linguist-generated=true`.
- **`README.md`**: Preserve the Spring Modulith architecture diagram, feature table, module file table, and `spring-petclinic/spring-petclinic-modulith` badges/URLs while integrating relevant canonical updates (Java requirements, container run commands, Docker image tags, etc.).

#### F. Tests & Structural Verification
- **Preserve Modulith Tests**: Keep `ModularityTests`, `VisitSchedulerTests` (`@ApplicationModuleTest`), `VetAssignmentTests` (`@ApplicationModuleTest`), and `VetRepositoryTests`.
- **Relocate New Canonical Tests**: Move any newly added canonical test classes out of flat packages (`owner/`, `vet/`, `system/`, `model/`) into their target module sub-packages (`owner/domain/`, `owner/ui/`, `vet/internal/`, `system/internal/`) and update their `package` and `import` statements. Keep `service/EntityUtils.java` deleted.
- **Replace `EntityUtils.getById(...)` in `ClinicServiceTests`**: New canonical tests in `ClinicServiceTests` frequently call `EntityUtils.getById(types, PetType.class, 1)`. Replace those calls with stream filtering:
  ```java
  types.stream().filter(t -> t.getId() == 1).findFirst().orElseThrow()
  ```
- **Adapt `ValidatorTests` Without `Person`**: Keep `ValidatorTests` validating `Owner` (populated with valid `address`, `city`, and `telephone`) instead of deleted `Person`, while adopting any new validation test methods from canonical.
- **Preserve Modulith Test Setups**:
  - `CrashControllerIntegrationTests`: keep `@ApplicationModuleTest(webEnvironment = RANDOM_PORT)` and `@TestPropertySource(...)` while adopting canonical's HTTP test client upgrades (e.g., `RestTestClient` + `@AutoConfigureRestTestClient`) and removing unused imports
  - `VisitControllerTests`: keep `@MockitoBean private VisitScheduler visitScheduler`
  - `VetControllerTests`: keep `@MockitoBean private VisitAssignmentRepository visitAssignmentRepository` and its stubbing
  - Root `@SpringBootTest` classes (`PetClinicIntegrationTests`, `PetClinicConcurrencyTests`, `MySqlIntegrationTests`, `PostgresIntegrationTests`): update entity/repository imports to `owner.domain.*` and `vet.internal.*`

---

### 5. Format, Verify, and Validate Both Builds

Both `spring-javaformat` and `nohttp` Checkstyle rules are enforced across the entire repository (including Markdown files under `.agents/` — use `https://` for external URLs).

1. **Apply Formatting**:
   ```bash
   ./mvnw -B spring-javaformat:apply
   ```
2. **Run Maven Build & Tests** (includes `nohttp`, formatting validation, `ModularityTests`, `I18nPropertiesSyncTest`, unit tests, and Testcontainers/Docker Compose integration tests — Docker is required for MySQL/PostgreSQL tests):
   ```bash
   ./mvnw -B test
   ```
   *(Note: on JVM shutdown after all tests pass, Surefire may occasionally log a 30s shutdown warning if Testcontainers stops MySQL before Spring Modulith's shutdown hook queries `EVENT_PUBLICATION`; check the summary line `Failures: 0, Errors: 0`.)*
3. **Run Gradle Verification** (also validates `:processAot` / `:compileAotJava` including Spring Modulith AOT processors, Checkstyle, CheckFormat, CycloneDX SBOM, and JaCoCo; do not combine `format` and `check` in the same invocation on Gradle 9+):
   ```bash
   ./gradlew check
   ```
4. **Sanity Check**:
   Confirm no conflict markers remain, `ModularityTests` generated docs cleanly in `target/spring-modulith-docs/`, and only intentional Modulith customizations differ from `canonical/main`:
   ```bash
   git diff --check
   ls -la target/spring-modulith-docs/
   git diff canonical/main --stat
   ```

---

### 6. Commit, Push, and Create the Pull Request

1. **Stage and Commit with DCO Sign-Off** (this repository enforces DCO via `.github/dco.yml`):
   ```bash
   git add -A
   git status
   git commit -s
   ```
   Keep the merge commit message (do not squash) so Git tracks the synchronized commit from `canonical/main`.
2. **Push and Open a Pull Request** (only when ready or requested by the maintainer):
   ```bash
   git push -u origin <branch-name>
   gh pr create \
     --base main \
     --title "Sync with canonical Spring PetClinic (Spring Boot <version>)" \
     --body "<summary of canonical changes, Spring Modulith version alignment, and verified invariants>"
   ```
   When merging the PR on GitHub, use a **merge commit** (not squash and merge) so the next synchronization starts cleanly from the latest synced canonical commit.
