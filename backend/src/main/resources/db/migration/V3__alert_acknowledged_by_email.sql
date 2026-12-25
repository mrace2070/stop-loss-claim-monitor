-- V3__alert_acknowledged_by_email.sql
-- Denormalize the acknowledger's email onto the alert row. The alert list
-- is a hot read path and joining app_user on every call just to render the
-- email prevents a covering-index-only scan as the table grows.
--
-- Backfill existing ACKNOWLEDGED rows from the current user table; new
-- acknowledgements write both the user id and the email snapshot.

ALTER TABLE alert ADD COLUMN acknowledged_by_email VARCHAR(200);

UPDATE alert a
   SET acknowledged_by_email = u.email
  FROM app_user u
 WHERE u.id = a.acknowledged_by_user_id
   AND a.acknowledged_by_user_id IS NOT NULL;
