DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM users GROUP BY lower(username) HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'Some usernames differ only in letter case. Rename or delete the duplicates and start the application again.';
    END IF;
END
$$;

CREATE UNIQUE INDEX IF NOT EXISTS ux_users_username_lower ON users (lower(username));
