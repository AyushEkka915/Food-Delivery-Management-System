# MEALISTA installation and migration lineages

MEALISTA has two intentionally distinct Flyway histories because the standard V2 seeds users, including an Admin, while the seedless V2 inserts only the role catalog. Never change either existing V2 or use Flyway repair to make the histories appear compatible.

## Fresh standard installation

Use the `fresh-install` Spring profile group. It activates `prod` and `standard-migrations`, which selects the standard `classpath:db/migration` location. A fresh database receives the standard V2 seed data, including its existing seeded Admin behavior. This path is not for a database created with the seedless bootstrap.

## First-admin bootstrap and its normal runtime

For a new empty database, use `admin-bootstrap` only for the one-shot bootstrap process. It applies `classpath:db/migration/seedless-install`; that V2 creates roles only. The bootstrap guard requires the bootstrap profile alone and checks that the application and Flyway URLs match the explicitly approved URL and database name.

After bootstrap succeeds, clear the bootstrap-only environment variables. Start normal MEALISTA with the `seedless-install` profile group. This group activates `prod` and `seedless-migrations`, which keeps Flyway on the same seedless migration lineage without requiring bootstrap account variables. The profile requires matching effective application and Flyway URLs, and sets both from `DB_URL`. Set the normal datasource variables (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`). For a separate migration account, also supply `SPRING_FLYWAY_USER` and `SPRING_FLYWAY_PASSWORD`.

Do not activate both installation groups together. The early profile validator rejects the combination rather than choosing a migration lineage.

Do not start this database with the standard migration location. Its V2 checksum is different and Flyway validation should reject the mismatch.

## Future migrations

Keep V1–V6 immutable. For each future schema version, add the same migration version and byte-identical SQL to both `db/migration` and `db/migration/seedless-install`, unless a reviewed migration explicitly needs lineage-specific behavior. Extend checksum tests to compare those copies. Keep the V2 files distinct and immutable. Never use Flyway repair to hide a mismatch.

The older `db/migration/admin-bootstrap` directory is retained for source/history continuity. New bootstrap runs and normal seedless installations use `db/migration/seedless-install`; do not add new migrations to the older directory.

## Operational checks

Before bootstrap, independently verify the empty target database, server identity, and schema-scoped grants. The source guard rejects the three protected database names but cannot verify DNS, proxy, or server identity. Keep both database users limited to the approved schema.

## MEALISTA bootstrap environment variable transition

Use the `MEALISTA_` names for new bootstrap procedures. For compatibility during the transition, the bootstrap guard and runner also accept the corresponding `MEALORA_` names. If both versions of a variable are set, they must match exactly; a mismatch fails before datasource or Flyway initialization and the error does not print either value. The YAML datasource and Flyway settings prefer `MEALISTA_` and fall back to `MEALORA_` only when the new name is absent. Remove legacy variables after migrating local operator scripts.

The mappings are prefix-only: `MEALISTA_ADMIN_BOOTSTRAP_ENABLED`, `MEALISTA_ADMIN_BOOTSTRAP_DB_URL`, `MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_URL`, `MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_NAME`, `MEALISTA_ADMIN_BOOTSTRAP_DB_USERNAME`, `MEALISTA_ADMIN_BOOTSTRAP_DB_PASSWORD`, `MEALISTA_ADMIN_BOOTSTRAP_FLYWAY_USERNAME`, `MEALISTA_ADMIN_BOOTSTRAP_FLYWAY_PASSWORD`, `MEALISTA_ADMIN_NAME`, `MEALISTA_ADMIN_EMAIL`, `MEALISTA_ADMIN_PHONE`, and `MEALISTA_ADMIN_PASSWORD`. Their legacy equivalents replace the `MEALISTA_` prefix with `MEALORA_`.

Future isolated sandbox setup documentation should use the proposed account names `mealista_bootstrap`, `mealista_migrator`, and `mealista_app`. These are naming recommendations only; this change does not create MySQL accounts or alter grants.
