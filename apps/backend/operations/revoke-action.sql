BEGIN ISOLATION LEVEL READ COMMITTED;
SELECT id AS locked_account_id FROM account
WHERE id = :'account_id'::uuid FOR UPDATE
\gset
DELETE FROM account_permission
WHERE account_id = :'locked_account_id'::uuid AND permission = :'permission';
COMMIT;
SELECT EXISTS (SELECT 1 FROM account_permission
  WHERE account_id = :'account_id'::uuid AND permission = :'permission') AS granted;
