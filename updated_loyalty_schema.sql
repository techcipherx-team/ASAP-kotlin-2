-- Updated Loyalty System Database Schema
-- This script creates the complete loyalty system with proper table structure

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- User actions table to track all user activities
CREATE TABLE IF NOT EXISTS public.user_actions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  action_type text NOT NULL,
  action_data text DEFAULT '{}'::text,
  created_at timestamptz DEFAULT now()
);

-- Thresholds table for defining loyalty point earning rules
CREATE TABLE IF NOT EXISTS public.thresholds (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  action text,
  threshold integer,
  threshold_value integer,
  created_at timestamptz DEFAULT now()
);

-- Add unique constraint for thresholds table
DO $$
DECLARE has_action BOOLEAN; has_duplicates BOOLEAN;
BEGIN
  SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='thresholds' AND column_name='action') INTO has_action;
  IF has_action THEN
    SELECT EXISTS(SELECT 1 FROM (SELECT action FROM public.thresholds GROUP BY action HAVING COUNT(*)>1) t) INTO has_duplicates;
    IF NOT has_duplicates AND NOT EXISTS(SELECT 1 FROM pg_constraint WHERE conname='uniq_thresholds_action') THEN
      ALTER TABLE public.thresholds ADD CONSTRAINT uniq_thresholds_action UNIQUE (action);
    END IF;
  END IF;
END $$;

-- Set default value for threshold_value
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='thresholds' AND column_name='threshold_value') THEN
    ALTER TABLE public.thresholds ALTER COLUMN threshold_value SET DEFAULT 0;
  END IF;
END $$;

-- Sync threshold and threshold_value columns
DO $$
DECLARE has_threshold BOOLEAN; has_threshold_value BOOLEAN;
BEGIN
  SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='thresholds' AND column_name='threshold') INTO has_threshold;
  SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='thresholds' AND column_name='threshold_value') INTO has_threshold_value;
  IF has_threshold AND has_threshold_value THEN
    UPDATE public.thresholds SET threshold_value = COALESCE(threshold_value, threshold) WHERE threshold_value IS NULL;
    UPDATE public.thresholds SET threshold = COALESCE(threshold, threshold_value) WHERE threshold IS NULL;
  END IF;
END $$;

-- Insert default email_sent threshold
DO $$
DECLARE has_action BOOLEAN; has_threshold BOOLEAN; has_threshold_value BOOLEAN;
BEGIN
  SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='thresholds' AND column_name='action') INTO has_action;
  SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='thresholds' AND column_name='threshold') INTO has_threshold;
  SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='thresholds' AND column_name='threshold_value') INTO has_threshold_value;
  IF has_action THEN
    IF has_threshold AND has_threshold_value THEN
      UPDATE public.thresholds SET threshold = 10, threshold_value = 10 WHERE action = 'email_sent';
      IF NOT FOUND THEN INSERT INTO public.thresholds(action, threshold, threshold_value) VALUES ('email_sent', 10, 10); END IF;
    ELSIF has_threshold_value THEN
      UPDATE public.thresholds SET threshold_value = 10 WHERE action = 'email_sent';
      IF NOT FOUND THEN INSERT INTO public.thresholds(action, threshold_value) VALUES ('email_sent', 10); END IF;
    ELSIF has_threshold THEN
      UPDATE public.thresholds SET threshold = 10 WHERE action = 'email_sent';
      IF NOT FOUND THEN INSERT INTO public.thresholds(action, threshold) VALUES ('email_sent', 10); END IF;
    ELSE
      INSERT INTO public.thresholds(action) VALUES ('email_sent');
    END IF;
  END IF;
END $$;

-- Action counter table to track counts per user per action
CREATE TABLE IF NOT EXISTS public.action_counter (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  action text NOT NULL,
  count integer NOT NULL DEFAULT 0,
  updated_at timestamptz DEFAULT now()
);

-- Add unique constraint for action_counter
DO $$
DECLARE has_duplicates BOOLEAN;
BEGIN
  SELECT EXISTS(SELECT 1 FROM (SELECT user_id, action FROM public.action_counter GROUP BY user_id, action HAVING COUNT(*)>1) t) INTO has_duplicates;
  IF NOT has_duplicates AND NOT EXISTS(SELECT 1 FROM pg_constraint WHERE conname='uniq_action_counter_user_action') THEN
    ALTER TABLE public.action_counter ADD CONSTRAINT uniq_action_counter_user_action UNIQUE (user_id, action);
  END IF;
END $$;

-- Create indexes for action_counter
CREATE INDEX IF NOT EXISTS idx_action_counter_user_id ON public.action_counter(user_id);
CREATE INDEX IF NOT EXISTS idx_action_counter_action ON public.action_counter(action);

-- Loyalty points by action table
CREATE TABLE IF NOT EXISTS public.loyalty_points_by_action (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  action text NOT NULL,
  points integer NOT NULL DEFAULT 0,
  loyalty_points integer DEFAULT 0,
  created_at timestamptz DEFAULT now(),
  updated_at timestamptz DEFAULT now()
);

-- Add unique constraint for loyalty_points_by_action
DO $$
DECLARE has_duplicates BOOLEAN;
BEGIN
  SELECT EXISTS(SELECT 1 FROM (SELECT user_id, action FROM public.loyalty_points_by_action GROUP BY user_id, action HAVING COUNT(*)>1) t) INTO has_duplicates;
  IF NOT has_duplicates AND NOT EXISTS(SELECT 1 FROM pg_constraint WHERE conname='uniq_loyalty_points_user_action') THEN
    ALTER TABLE public.loyalty_points_by_action ADD CONSTRAINT uniq_loyalty_points_user_action UNIQUE (user_id, action);
  END IF;
END $$;

-- Create indexes for loyalty_points_by_action
CREATE INDEX IF NOT EXISTS idx_lpba_user_id ON public.loyalty_points_by_action(user_id);
CREATE INDEX IF NOT EXISTS idx_lpba_action ON public.loyalty_points_by_action(action);

-- Total loyalty points table
CREATE TABLE IF NOT EXISTS public.total_loyalty_points (
  user_id text PRIMARY KEY,
  total_points integer NOT NULL DEFAULT 0,
  updated_at timestamptz DEFAULT now()
);

-- Loyalty transactions table
CREATE TABLE IF NOT EXISTS public.loyalty_transactions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  action text,
  type text,
  points integer,
  points_used integer,
  created_at timestamptz DEFAULT now(),
  meta jsonb DEFAULT '{}'::jsonb
);

-- Create indexes for loyalty_transactions
CREATE INDEX IF NOT EXISTS idx_loyalty_transactions_user_id ON public.loyalty_transactions(user_id);
CREATE INDEX IF NOT EXISTS idx_loyalty_transactions_created_at ON public.loyalty_transactions(created_at);

-- Function to update total points automatically
CREATE OR REPLACE FUNCTION public.update_total_points() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p integer;
BEGIN
  p := COALESCE(NEW.points, NEW.points_used, 0);
  UPDATE public.total_loyalty_points SET total_points = total_points + p, updated_at = now() WHERE user_id = NEW.user_id;
  IF NOT FOUND THEN INSERT INTO public.total_loyalty_points(user_id, total_points, updated_at) VALUES (NEW.user_id, p, now()); END IF;
  RETURN NEW;
END;
$$;

-- Create trigger for automatic total points update
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname='loyalty_transactions_after_insert') THEN
    CREATE TRIGGER loyalty_transactions_after_insert AFTER INSERT ON public.loyalty_transactions FOR EACH ROW EXECUTE FUNCTION public.update_total_points();
  END IF;
END $$;

-- Enable Row Level Security
ALTER TABLE public.user_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.thresholds ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.action_counter ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_points_by_action ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.total_loyalty_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_transactions ENABLE ROW LEVEL SECURITY;

-- Create RLS policies
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='user_actions_auth_all') THEN
    CREATE POLICY user_actions_auth_all ON public.user_actions FOR ALL TO authenticated USING ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id)) WITH CHECK ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id));
  END IF;
END $$;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='thresholds_auth_read') THEN
    CREATE POLICY thresholds_auth_read ON public.thresholds FOR SELECT TO authenticated USING (true);
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='thresholds_auth_write') THEN
    CREATE POLICY thresholds_auth_write ON public.thresholds FOR INSERT TO authenticated WITH CHECK (true);
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='thresholds_auth_update') THEN
    CREATE POLICY thresholds_auth_update ON public.thresholds FOR UPDATE TO authenticated USING (true) WITH CHECK (true);
  END IF;
END $$;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='action_counter_auth_all') THEN
    CREATE POLICY action_counter_auth_all ON public.action_counter FOR ALL TO authenticated USING ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id)) WITH CHECK ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id));
  END IF;
END $$;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='lpba_auth_all') THEN
    CREATE POLICY lpba_auth_all ON public.loyalty_points_by_action FOR ALL TO authenticated USING ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id)) WITH CHECK ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id));
  END IF;
END $$;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='loyalty_tx_auth_all') THEN
    CREATE POLICY loyalty_tx_auth_all ON public.loyalty_transactions FOR ALL TO authenticated USING ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id)) WITH CHECK ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id));
  END IF;
END $$;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='total_points_auth_all') THEN
    CREATE POLICY total_points_auth_all ON public.total_loyalty_points FOR ALL TO authenticated USING ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id)) WITH CHECK ((auth.uid()::text = user_id) OR (auth.jwt() ->> 'email' = user_id));
  END IF;
END $$;
