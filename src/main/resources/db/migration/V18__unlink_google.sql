-- Patients can unlink Google from their account (OPEN_QUESTIONS #37): the app role may
-- delete their link. Additive for the running release.
DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;
  EXECUTE format('GRANT DELETE ON user_identities TO %I', app);
END $$;
