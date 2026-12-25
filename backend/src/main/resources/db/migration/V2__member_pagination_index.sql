-- V2__member_pagination_index.sql
-- Covering index for the paginated newest-first member listing
-- (MemberController: ORDER BY created_at DESC, id DESC within a group).
-- At 10k+ members per group the existing idx_member_group (group_id) would
-- still filter cheaply, but PostgreSQL would then sort in memory. This
-- composite lets the index-scan return rows in order and bound work to the
-- requested page.

CREATE INDEX IF NOT EXISTS idx_member_group_created
    ON member (group_id, created_at DESC, id DESC);
