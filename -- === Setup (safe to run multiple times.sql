-- === Setup (safe to run multiple times) ===
BEGIN;

CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- === Functions ===

-- Get or create a user UUID by email
CREATE OR REPLACE FUNCTION public.get_or_create_user(p_email TEXT)
RETURNS UUID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_user_id UUID;
BEGIN
    SELECT user_id INTO v_user_id
    FROM public.users
    WHERE email = p_email
    LIMIT 1;

    IF v_user_id IS NULL THEN
        INSERT INTO public.users (email, created_at, updated_at)
        VALUES (p_email, NOW(), NOW())
        RETURNING user_id INTO v_user_id;
    END IF;

    RETURN v_user_id;
END;
$$;

-- Increment action count and award points only when threshold boundary is hit
CREATE OR REPLACE FUNCTION public.increment_action_and_check_threshold(
    p_user_id UUID,
    p_action_type TEXT DEFAULT 'email_sent'
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_new_count INTEGER;
    v_threshold INTEGER;
    v_points_to_award INTEGER;
    v_total_points INTEGER;
    v_points_awarded_this_time INTEGER := 0;
    v_result JSONB;
BEGIN
    -- Threshold config
    SELECT threshold_count, points_awarded
    INTO v_threshold, v_points_to_award
    FROM public.loyalty_thresholds
    WHERE action_type = p_action_type;

    IF v_threshold IS NULL THEN
        v_threshold := 10;
        v_points_to_award := 1;
    END IF;

    -- Increment counter with atomic upsert
    INSERT INTO public.action_counter (user_id, action_type, count, created_at, updated_at)
    VALUES (p_user_id, p_action_type, 1, NOW(), NOW())
    ON CONFLICT (user_id, action_type)
    DO UPDATE SET
        count = action_counter.count + 1,
        updated_at = NOW()
    RETURNING count INTO v_new_count;

    -- Award points only when boundary crossed (e.g., 10, 20, 30…)
    IF (v_new_count % v_threshold) = 0 THEN
        v_points_awarded_this_time := v_points_to_award;

        INSERT INTO public.loyalty_transactions (user_id, action_type, transaction_type, points, description, created_at)
        VALUES (p_user_id, p_action_type, 'earned', v_points_awarded_this_time,
                'Threshold reached at ' || v_new_count || ' for ' || p_action_type, NOW());

        INSERT INTO public.total_loyalty_points (user_id, total_points, created_at, updated_at)
        VALUES (p_user_id, v_points_awarded_this_time, NOW(), NOW())
        ON CONFLICT (user_id)
        DO UPDATE SET
            total_points = total_loyalty_points.total_points + v_points_awarded_this_time,
            updated_at = NOW()
        RETURNING total_points INTO v_total_points;
    ELSE
        SELECT COALESCE(total_points, 0) INTO v_total_points
        FROM public.total_loyalty_points
        WHERE user_id = p_user_id;
    END IF;

    v_result := jsonb_build_object(
        'user_id', p_user_id,
        'action_type', p_action_type,
        'action_count', v_new_count,
        'threshold', v_threshold,
        'points_awarded', v_points_awarded_this_time,
        'total_points', COALESCE(v_total_points, 0),
        'actions_until_next_threshold', v_threshold - (v_new_count % v_threshold),
        'threshold_met', (v_new_count % v_threshold) = 0
    );

    RETURN v_result;
END;
$$;

-- Get summary for UI
CREATE OR REPLACE FUNCTION public.get_user_loyalty_summary(p_user_id UUID)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_total_points INTEGER;
    v_email_count INTEGER := 0;
    v_threshold INTEGER := 10;
    v_points_to_award INTEGER := 1;
    v_result JSONB;
BEGIN
    SELECT COALESCE(total_points, 0) INTO v_total_points
    FROM public.total_loyalty_points
    WHERE user_id = p_user_id;

    SELECT COALESCE(count, 0) INTO v_email_count
    FROM public.action_counter
    WHERE user_id = p_user_id AND action_type = 'email_sent';

    SELECT threshold_count, points_awarded
    INTO v_threshold, v_points_to_award
    FROM public.loyalty_thresholds
    WHERE action_type = 'email_sent';

    v_result := jsonb_build_object(
        'user_id', p_user_id,
        'total_points', v_total_points,
        'email_count', v_email_count,
        'email_threshold', v_threshold,
        'points_per_threshold', v_points_to_award,
        'emails_until_next_point', v_threshold - (v_email_count % v_threshold),
        'email_points_earned', (v_email_count / v_threshold) * v_points_to_award
    );

    RETURN v_result;
END;
$$;

-- === RLS: enable and fix policies ===

ALTER TABLE public.users                ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.action_counter       ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.total_loyalty_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_transactions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_thresholds   ENABLE ROW LEVEL SECURITY;

-- Drop old policies if present to avoid duplicates
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='users' AND policyname='Users can view own data') THEN
    DROP POLICY "Users can view own data" ON public.users;
  END IF;
  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='users' AND policyname='Users can update own data') THEN
    DROP POLICY "Users can update own data" ON public.users;
  END IF;

  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='action_counter' AND policyname='Users can view own action counts') THEN
    DROP POLICY "Users can view own action counts" ON public.action_counter;
  END IF;
  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='action_counter' AND policyname='Users can update own action counts') THEN
    DROP POLICY "Users can update own action counts" ON public.action_counter;
  END IF;

  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='total_loyalty_points' AND policyname='Users can view own total points') THEN
    DROP POLICY "Users can view own total points" ON public.total_loyalty_points;
  END IF;
  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='total_loyalty_points' AND policyname='Users can update own total points') THEN
    DROP POLICY "Users can update own total points" ON public.total_loyalty_points;
  END IF;

  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='loyalty_transactions' AND policyname='Users can view own transactions') THEN
    DROP POLICY "Users can view own transactions" ON public.loyalty_transactions;
  END IF;
  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='loyalty_transactions' AND policyname='Users can create own transactions') THEN
    DROP POLICY "Users can create own transactions" ON public.loyalty_transactions;
  END IF;

  IF EXISTS (SELECT 1 FROM pg_policies WHERE schemaname='public' AND tablename='loyalty_thresholds' AND policyname='Authenticated users can view thresholds') THEN
    DROP POLICY "Authenticated users can view thresholds" ON public.loyalty_thresholds;
  END IF;
END $$;

-- Users table policies (tie to JWT email)
CREATE POLICY "Users can view own data" ON public.users
  FOR SELECT USING (email = auth.jwt() ->> 'email');

CREATE POLICY "Users can update own data" ON public.users
  FOR UPDATE USING (email = auth.jwt() ->> 'email');

-- Action counter policies
CREATE POLICY "Users can view own action counts" ON public.action_counter
  FOR SELECT USING (
    user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email')
  );

CREATE POLICY "Users can update own action counts" ON public.action_counter
  FOR UPDATE USING (
    user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email')
  );

CREATE POLICY "Users can create own action counts" ON public.action_counter
  FOR INSERT WITH CHECK (
    user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email')
  );

-- Total points policies
CREATE POLICY "Users can view own total points" ON public.total_loyalty_points
  FOR SELECT USING (
    user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email')
  );

CREATE POLICY "Users can update own total points" ON public.total_loyalty_points
  FOR UPDATE USING (
    user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email')
  );

CREATE POLICY "Users can create own total points" ON public.total_loyalty_points
  FOR INSERT WITH CHECK (
    user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email')
  );

-- Transactions policies
CREATE POLICY "Users can view own transactions" ON public.loyalty_transactions
  FOR SELECT USING (
    user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email')
  );

CREATE POLICY "Users can create own transactions" ON public.loyalty_transactions
  FOR INSERT WITH CHECK (
    user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email')
  );

-- Thresholds readable by authenticated users
CREATE POLICY "Authenticated users can view thresholds" ON public.loyalty_thresholds
  FOR SELECT USING (auth.role() = 'authenticated');

-- Grants
GRANT EXECUTE ON FUNCTION public.get_or_create_user TO authenticated;
GRANT EXECUTE ON FUNCTION public.increment_action_and_check_threshold TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_user_loyalty_summary TO authenticated;

COMMIT;