-- Display names. Plain text like email and phone (decided by the project owner); never
-- logged. Nullable because accounts created before this release have none; the API
-- requires both for every new account.
ALTER TABLE users
  ADD COLUMN first_name varchar(100),
  ADD COLUMN last_name  varchar(100);
