-- ============================================================
-- BADSHAH AI v8.1.2 — Migration 036: first-login identities + code artifacts
-- WRITTEN 2026-12-04 (v8.1.2 Issue 6) — NOT RUN.
-- DO NOT RUN until a separate Boss approval is given; the run itself is
-- approval-gated like 018–034. Number 036: 034 is the secret-chat
-- password (apk/), 035 is the staged workforce schema — both skipped.
--
-- The Worker (v8.1.2) degrades gracefully while 036 is unrun:
-- GET/POST /api/first-login answer an honest 503 FIRST_LOGIN_NOT_READY
-- and GET/POST /api/code-sync answer 503 CODE_SYNC_NOT_READY when the
-- tables are absent; the client keeps its local cache (ba_first_login_line,
-- ba_code_outbox) and the chat UI works. The client sync (bh-app.js
-- bhFirstLoginHandshake / bhQueueCodeArtifact / bhFlushCodeQueue) and the
-- worker routes (handleFirstLogin / handleCodeSync) must be live BEFORE
-- (or with) this run.
--
-- Idempotent: safe to re-run (CREATE TABLE IF NOT EXISTS, CREATE INDEX
-- IF NOT EXISTS, DROP POLICY IF EXISTS guards the policy creates;
-- ENABLE ROW LEVEL SECURITY is a no-op the second time; REVOKE / GRANT
-- are idempotent).
--
-- Chat sync REUSES 033's chat_sessions + chat_messages (verified shape,
-- 2026-12-04) — this migration creates NO chat tables. 036 depends on
-- nothing but its own two tables.
--
-- user_id is TEXT (Firebase uid), NOT uuid / auth.users — the live 033
-- pattern (web_users.firebase_uid is text; the worker keys every query by
-- the verified Firebase uid). This deliberately deviates from Design §6.2's
-- uuid sketch; TEXT matches the live app and the 033 precedent.
--
-- What it does:
--   1. Creates first_login_identities (one row per phone, ever):
--      device_anchor UNIQUE — the first login for an anchor is recorded
--      once and NEVER overwritten (the worker checks before inserting).
--   2. Creates code_artifacts (one row per coding-session capture):
--      project / language / summary / snippet — summaries only, never
--      full file dumps (client + server both cap the snippet at 2000).
--   3. Indexes for the worker's queries (owner + created).
--   4. ENABLE ROW LEVEL SECURITY on both tables.
--   5. One "... service role" policy per table (FOR ALL using
--      auth.role() = 'service_role' WITH CHECK same) — the 031/032/033
--      pattern. NO anon/authenticated policies: the worker uses the
--      service key and enforces user_id=eq.<verified uid> on every query.
--   6. REVOKE ALL from anon, authenticated; GRANT ALL to service_role.
-- NO seed rows. NO data changes to any existing table. NO function
-- changes. NO contact / SMS / call-log / gallery / location columns —
-- bounds from the Plan §6.1: facts only from typed/said/coded + profile
-- + permission-covered device facts.
-- ============================================================

create table if not exists public.first_login_identities (
  id uuid primary key default gen_random_uuid(),
  user_id text not null,
  device_anchor text not null unique,
  device_label text,
  first_login_at timestamptz not null default now(),
  created_at timestamptz not null default now()
);

create table if not exists public.code_artifacts (
  id uuid primary key default gen_random_uuid(),
  user_id text not null,
  project text,
  language text,
  summary text not null,
  snippet text,
  created_at timestamptz not null default now()
);

create index if not exists first_login_identities_user_idx
  on public.first_login_identities (user_id, first_login_at);
create index if not exists code_artifacts_user_idx
  on public.code_artifacts (user_id, created_at desc);

alter table public.first_login_identities enable row level security;
alter table public.code_artifacts enable row level security;

drop policy if exists "first_login_identities service role"
  on public.first_login_identities;
create policy "first_login_identities service role"
  on public.first_login_identities for all
  using (auth.role() = 'service_role')
  with check (auth.role() = 'service_role');

drop policy if exists "code_artifacts service role"
  on public.code_artifacts;
create policy "code_artifacts service role"
  on public.code_artifacts for all
  using (auth.role() = 'service_role')
  with check (auth.role() = 'service_role');

revoke all on public.first_login_identities from anon, authenticated;
revoke all on public.code_artifacts from anon, authenticated;
grant all on public.first_login_identities to service_role;
grant all on public.code_artifacts to service_role;
