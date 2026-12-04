BEGIN ISOLATION LEVEL READ COMMITTED;
SELECT id AS locked_account_id FROM account
WHERE id = :'account_id'::uuid FOR UPDATE
\gset
INSERT INTO account_permission(account_id, permission)
VALUES (:'locked_account_id'::uuid, :'permission')
ON CONFLICT (account_id, permission) DO NOTHING;
COMMIT;
SELECT EXISTS (SELECT 1 FROM account_permission
  WHERE account_id = :'account_id'::uuid AND permission = :'permission') AS granted;
