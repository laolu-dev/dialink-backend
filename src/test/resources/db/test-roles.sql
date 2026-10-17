-- Test-only: mirrors production, where the app connects as a non-owner,
-- non-superuser role. Runs once when the Testcontainers database starts.
CREATE ROLE dialink_app LOGIN PASSWORD 'dialink_app_test_only' NOSUPERUSER NOCREATEDB NOCREATEROLE;
