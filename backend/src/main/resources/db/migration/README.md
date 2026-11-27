# Database migrations

Flyway migrations live here once the database is added in phase 1, named
`V<n>__<description>.sql` (for example `V1__identity_schema.sql`). They are
forward-only: a released migration is never edited, a new one is added instead.
See the Database Design document for the tables and naming rules.
