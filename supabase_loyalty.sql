-- Users and actions base schema
CREATE TABLE IF NOT EXISTS public.users (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  name text NOT NULL,
  email text NOT NULL UNIQUE,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

CREATE TABLE IF NOT EXISTS public.user_actions (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  action_type text NOT NULL,
  action_data jsonb DEFAULT '{}'::jsonb,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- Indexes
-- (Indexes will be created after migrations, guarded by column existence)

-- Permissions
GRANT ALL ON public.users TO anon;
GRANT ALL ON public.users TO authenticated;
GRANT ALL ON public.user_actions TO anon;
GRANT ALL ON public.user_actions TO authenticated;

-- Trigger for updated_at
CREATE OR REPLACE FUNCTION update_updated_at_column()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = timezone('utc'::text, now());
    RETURN NEW;
END;
$$ language 'plpgsql';

DROP TRIGGER IF EXISTS update_users_updated_at ON public.users;
CREATE TRIGGER update_users_updated_at
    BEFORE UPDATE ON public.users
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();

-- Loyalty flow tables
CREATE TABLE IF NOT EXISTS public.thresholds (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  action text NOT NULL UNIQUE,
  threshold int8 NOT NULL DEFAULT 1
);

CREATE TABLE IF NOT EXISTS public.action_counter (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  action text NOT NULL,
  count int8 NOT NULL DEFAULT 0,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  UNIQUE (user_id, action)
);

-- (Index created after migrations)

CREATE TABLE IF NOT EXISTS public.loyalty_points_by_action (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  action text NOT NULL,
  points int8 NOT NULL DEFAULT 0,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  UNIQUE (user_id, action)
);

-- (Index created after migrations)

CREATE TABLE IF NOT EXISTS public.total_loyalty_points (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL UNIQUE,
  total_points int8 NOT NULL DEFAULT 0,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- (Index created after migrations)

CREATE TABLE IF NOT EXISTS public.loyalty_transactions (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  type text NOT NULL,
  reason text NULL,
  action text NULL,
  points_used int8 NOT NULL DEFAULT 0,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- (Index created after migrations)
GRANT ALL ON public.thresholds TO anon;
GRANT ALL ON public.thresholds TO authenticated;
GRANT ALL ON public.action_counter TO anon;
GRANT ALL ON public.action_counter TO authenticated;
GRANT ALL ON public.loyalty_points_by_action TO anon;
GRANT ALL ON public.loyalty_points_by_action TO authenticated;
GRANT ALL ON public.total_loyalty_points TO anon;
GRANT ALL ON public.total_loyalty_points TO authenticated;
GRANT ALL ON public.loyalty_transactions TO anon;
GRANT ALL ON public.loyalty_transactions TO authenticated;

-- Enable Row Level Security and policies
ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.thresholds ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.action_counter ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_points_by_action ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.total_loyalty_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_transactions ENABLE ROW LEVEL SECURITY;

-- Permissive policies for authenticated role
CREATE POLICY users_select_auth ON public.users FOR SELECT TO authenticated USING (true);
CREATE POLICY users_insert_auth ON public.users FOR INSERT TO authenticated WITH CHECK (true);
CREATE POLICY users_update_auth ON public.users FOR UPDATE TO authenticated USING (true) WITH CHECK (true);

CREATE POLICY user_actions_select_auth ON public.user_actions FOR SELECT TO authenticated USING (true);
CREATE POLICY user_actions_insert_auth ON public.user_actions FOR INSERT TO authenticated WITH CHECK (true);

CREATE POLICY thresholds_select_auth ON public.thresholds FOR SELECT TO authenticated USING (true);
CREATE POLICY thresholds_insert_auth ON public.thresholds FOR INSERT TO authenticated WITH CHECK (true);
CREATE POLICY thresholds_update_auth ON public.thresholds FOR UPDATE TO authenticated USING (true) WITH CHECK (true);

CREATE POLICY action_counter_select_auth ON public.action_counter FOR SELECT TO authenticated USING (true);
CREATE POLICY action_counter_insert_auth ON public.action_counter FOR INSERT TO authenticated WITH CHECK (true);
CREATE POLICY action_counter_update_auth ON public.action_counter FOR UPDATE TO authenticated USING (true) WITH CHECK (true);

CREATE POLICY loyalty_points_by_action_select_auth ON public.loyalty_points_by_action FOR SELECT TO authenticated USING (true);
CREATE POLICY loyalty_points_by_action_insert_auth ON public.loyalty_points_by_action FOR INSERT TO authenticated WITH CHECK (true);
CREATE POLICY loyalty_points_by_action_update_auth ON public.loyalty_points_by_action FOR UPDATE TO authenticated USING (true) WITH CHECK (true);

CREATE POLICY total_loyalty_points_select_auth ON public.total_loyalty_points FOR SELECT TO authenticated USING (true);
CREATE POLICY total_loyalty_points_insert_auth ON public.total_loyalty_points FOR INSERT TO authenticated WITH CHECK (true);
CREATE POLICY total_loyalty_points_update_auth ON public.total_loyalty_points FOR UPDATE TO authenticated USING (true) WITH CHECK (true);

CREATE POLICY loyalty_transactions_select_auth ON public.loyalty_transactions FOR SELECT TO authenticated USING (true);
CREATE POLICY loyalty_transactions_insert_auth ON public.loyalty_transactions FOR INSERT TO authenticated WITH CHECK (true);

-- Seed: threshold for email_sent
INSERT INTO public.thresholds(action, threshold)
VALUES ('email_sent', 10)
ON CONFLICT (action) DO UPDATE SET threshold = EXCLUDED.threshold;

-- Migration: ensure required columns exist for existing tables
ALTER TABLE public.user_actions
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS action_type text,
  ADD COLUMN IF NOT EXISTS action_data jsonb DEFAULT '{}'::jsonb,
  ADD COLUMN IF NOT EXISTS created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

ALTER TABLE public.action_counter
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS action text,
  ADD COLUMN IF NOT EXISTS count int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

ALTER TABLE public.loyalty_points_by_action
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS action text,
  ADD COLUMN IF NOT EXISTS points int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

ALTER TABLE public.total_loyalty_points
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS total_points int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

ALTER TABLE public.loyalty_transactions
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS type text,
  ADD COLUMN IF NOT EXISTS reason text,
  ADD COLUMN IF NOT EXISTS action text,
  ADD COLUMN IF NOT EXISTS points_used int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

-- Ensure unique constraints exist
DO $$ BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'uniq_action_counter_user_action'
  ) THEN
    ALTER TABLE public.action_counter
      ADD CONSTRAINT uniq_action_counter_user_action UNIQUE (user_id, action);
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'uniq_loyalty_points_by_action_user_action'
  ) THEN
    ALTER TABLE public.loyalty_points_by_action
      ADD CONSTRAINT uniq_loyalty_points_by_action_user_action UNIQUE (user_id, action);
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'uniq_total_loyalty_points_user'
  ) THEN
    ALTER TABLE public.total_loyalty_points
      ADD CONSTRAINT uniq_total_loyalty_points_user UNIQUE (user_id);
  END IF;
END $$;

-- Guarded index creation (only if columns exist)
DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='users' AND column_name='email') THEN
    CREATE INDEX IF NOT EXISTS idx_users_email ON public.users(email);
  END IF;
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='users' AND column_name='created_at') THEN
    CREATE INDEX IF NOT EXISTS idx_users_created_at ON public.users(created_at);
  END IF;
END $$;

DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='user_actions' AND column_name='user_id') THEN
    CREATE INDEX IF NOT EXISTS idx_user_actions_user_id ON public.user_actions(user_id);
  END IF;
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='user_actions' AND column_name='action_type') THEN
    CREATE INDEX IF NOT EXISTS idx_user_actions_action_type ON public.user_actions(action_type);
  END IF;
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='user_actions' AND column_name='created_at') THEN
    CREATE INDEX IF NOT EXISTS idx_user_actions_created_at ON public.user_actions(created_at);
  END IF;
END $$;

DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='action_counter' AND column_name='user_id') AND
     EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='action_counter' AND column_name='action') THEN
    CREATE INDEX IF NOT EXISTS idx_action_counter_user_action ON public.action_counter(user_id, action);
  END IF;
END $$;

DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='loyalty_points_by_action' AND column_name='user_id') AND
     EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='loyalty_points_by_action' AND column_name='action') THEN
    CREATE INDEX IF NOT EXISTS idx_loyalty_points_user_action ON public.loyalty_points_by_action(user_id, action);
  END IF;
END $$;

DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='total_loyalty_points' AND column_name='user_id') THEN
    CREATE INDEX IF NOT EXISTS idx_total_points_user ON public.total_loyalty_points(user_id);
  END IF;
END $$;

DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='loyalty_transactions' AND column_name='user_id') THEN
    CREATE INDEX IF NOT EXISTS idx_loyalty_transactions_user ON public.loyalty_transactions(user_id);
  END IF;
END $$;
