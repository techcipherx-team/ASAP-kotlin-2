CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE IF NOT EXISTS public.user_actions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  action_type text NOT NULL,
  action_data jsonb DEFAULT '{}'::jsonb,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

CREATE TABLE IF NOT EXISTS public.thresholds (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  action text NOT NULL UNIQUE,
  threshold int4 NOT NULL
);

CREATE TABLE IF NOT EXISTS public.action_counter (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  action text NOT NULL,
  count int8 NOT NULL DEFAULT 0,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  UNIQUE (user_id, action)
);

CREATE TABLE IF NOT EXISTS public.loyalty_points_by_action (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  action text NOT NULL,
  points int8 NOT NULL DEFAULT 0,
  loyalty_points int8 DEFAULT 0,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  UNIQUE (user_id, action)
);

CREATE TABLE IF NOT EXISTS public.total_loyalty_points (
  user_id text PRIMARY KEY,
  total_points int8 NOT NULL DEFAULT 0,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

CREATE TABLE IF NOT EXISTS public.loyalty_transactions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  type text NOT NULL,
  action text,
  points int8 NOT NULL DEFAULT 0,
  points_used int8 NOT NULL DEFAULT 0,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

ALTER TABLE public.user_actions
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS action_type text,
  ADD COLUMN IF NOT EXISTS action_data jsonb DEFAULT '{}'::jsonb,
  ADD COLUMN IF NOT EXISTS created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

ALTER TABLE public.thresholds
  ADD COLUMN IF NOT EXISTS action text,
  ADD COLUMN IF NOT EXISTS threshold int4;

ALTER TABLE public.action_counter
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS action text,
  ADD COLUMN IF NOT EXISTS count int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

ALTER TABLE public.loyalty_points_by_action
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS action text,
  ADD COLUMN IF NOT EXISTS points int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS loyalty_points int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

ALTER TABLE public.total_loyalty_points
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS total_points int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

ALTER TABLE public.loyalty_transactions
  ADD COLUMN IF NOT EXISTS user_id text,
  ADD COLUMN IF NOT EXISTS type text,
  ADD COLUMN IF NOT EXISTS action text,
  ADD COLUMN IF NOT EXISTS points int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS points_used int8 DEFAULT 0,
  ADD COLUMN IF NOT EXISTS created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL;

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

INSERT INTO public.thresholds(action, threshold)
VALUES ('email_sent', 10)
ON CONFLICT (action) DO UPDATE SET threshold = EXCLUDED.threshold;

CREATE OR REPLACE FUNCTION public.increment_action_and_award_points(
  p_user_id text,
  p_action text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE
  v_threshold int4;
  v_new_count int8;
  v_prev_count int8;
  v_prev_q int8;
  v_new_q int8;
  v_award int8;
  v_remainder int8;
  v_total int8;
BEGIN
  SELECT threshold INTO v_threshold FROM public.thresholds WHERE action = p_action;
  IF v_threshold IS NULL THEN
    INSERT INTO public.thresholds(action, threshold) VALUES (p_action, 10)
    ON CONFLICT (action) DO UPDATE SET threshold = EXCLUDED.threshold;
    SELECT threshold INTO v_threshold FROM public.thresholds WHERE action = p_action;
  END IF;

  WITH upsert AS (
    INSERT INTO public.action_counter(user_id, action, count, updated_at)
    VALUES (p_user_id, p_action, 1, timezone('utc'::text, now()))
    ON CONFLICT (user_id, action)
    DO UPDATE SET count = public.action_counter.count + 1, updated_at = timezone('utc'::text, now())
    RETURNING count
  ) SELECT count INTO v_new_count FROM upsert;

  v_prev_count := GREATEST(v_new_count - 1, 0);
  v_prev_q := v_prev_count / v_threshold;
  v_new_q := v_new_count / v_threshold;
  v_award := v_new_q - v_prev_q;
  IF v_award > 0 THEN
    INSERT INTO public.loyalty_transactions(user_id, type, action, points, points_used, created_at)
    VALUES (p_user_id, 'credit', p_action, v_award, v_award, timezone('utc'::text, now()));

    UPDATE public.total_loyalty_points SET total_points = total_points + v_award, updated_at = timezone('utc'::text, now()) WHERE user_id = p_user_id;
    IF NOT FOUND THEN
      INSERT INTO public.total_loyalty_points(user_id, total_points, updated_at)
      VALUES (p_user_id, v_award, timezone('utc'::text, now()));
    END IF;

    UPDATE public.loyalty_points_by_action SET points = points + v_award, loyalty_points = COALESCE(loyalty_points, 0) + v_award, updated_at = timezone('utc'::text, now())
    WHERE user_id = p_user_id AND action = p_action;
    IF NOT FOUND THEN
      INSERT INTO public.loyalty_points_by_action(user_id, action, points, loyalty_points, updated_at)
      VALUES (p_user_id, p_action, v_award, v_award, timezone('utc'::text, now()));
    END IF;
  END IF;

  v_remainder := v_new_count % v_threshold;
  SELECT COALESCE(total_points, 0) INTO v_total FROM public.total_loyalty_points WHERE user_id = p_user_id;

  RETURN jsonb_build_object(
    'user_id', p_user_id,
    'action', p_action,
    'new_count', v_new_count,
    'threshold', v_threshold,
    'points_awarded', v_award,
    'total_points', v_total,
    'emails_until_next_point', CASE WHEN v_remainder = 0 THEN v_threshold ELSE v_threshold - v_remainder END
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.process_user_action_trigger()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
BEGIN
  PERFORM public.increment_action_and_award_points_by_email(NEW.user_id, NEW.action_type);
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_process_user_action ON public.user_actions;
CREATE TRIGGER trg_process_user_action
AFTER INSERT ON public.user_actions
FOR EACH ROW
EXECUTE FUNCTION public.process_user_action_trigger();

ALTER TABLE public.user_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.thresholds ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.action_counter ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_points_by_action ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.total_loyalty_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_transactions ENABLE ROW LEVEL SECURITY;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'user_actions_rls') THEN
    CREATE POLICY user_actions_rls ON public.user_actions FOR ALL TO authenticated USING (auth.jwt() ->> 'email' = user_id) WITH CHECK (auth.jwt() ->> 'email' = user_id);
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'thresholds_read') THEN
    CREATE POLICY thresholds_read ON public.thresholds FOR SELECT TO authenticated USING (true);
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'thresholds_write') THEN
    CREATE POLICY thresholds_write ON public.thresholds FOR INSERT TO authenticated WITH CHECK (true);
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'thresholds_update') THEN
    CREATE POLICY thresholds_update ON public.thresholds FOR UPDATE TO authenticated USING (true) WITH CHECK (true);
  END IF;
END $$;

DO $$
DECLARE v_type text;
BEGIN
  SELECT data_type INTO v_type FROM information_schema.columns WHERE table_schema='public' AND table_name='action_counter' AND column_name='user_id';
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='action_counter_rls') THEN
    IF v_type = 'uuid' THEN
      EXECUTE 'CREATE POLICY action_counter_rls ON public.action_counter FOR ALL TO authenticated
        USING (EXISTS (SELECT 1 FROM public.users u WHERE u.user_id = user_id AND u.email = auth.jwt() ->> ''email''))
        WITH CHECK (EXISTS (SELECT 1 FROM public.users u WHERE u.user_id = user_id AND u.email = auth.jwt() ->> ''email''))';
    ELSE
      EXECUTE 'CREATE POLICY action_counter_rls ON public.action_counter FOR ALL TO authenticated
        USING (auth.jwt() ->> ''email'' = user_id)
        WITH CHECK (auth.jwt() ->> ''email'' = user_id)';
    END IF;
  END IF;
END $$;

DO $$
DECLARE v_type text;
BEGIN
  SELECT data_type INTO v_type FROM information_schema.columns WHERE table_schema='public' AND table_name='loyalty_points_by_action' AND column_name='user_id';
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='lpba_rls') THEN
    IF v_type = 'uuid' THEN
      EXECUTE 'CREATE POLICY lpba_rls ON public.loyalty_points_by_action FOR ALL TO authenticated
        USING (EXISTS (SELECT 1 FROM public.users u WHERE u.user_id = user_id AND u.email = auth.jwt() ->> ''email''))
        WITH CHECK (EXISTS (SELECT 1 FROM public.users u WHERE u.user_id = user_id AND u.email = auth.jwt() ->> ''email''))';
    ELSE
      EXECUTE 'CREATE POLICY lpba_rls ON public.loyalty_points_by_action FOR ALL TO authenticated
        USING (auth.jwt() ->> ''email'' = user_id)
        WITH CHECK (auth.jwt() ->> ''email'' = user_id)';
    END IF;
  END IF;
END $$;

DO $$
DECLARE v_type text;
BEGIN
  SELECT data_type INTO v_type FROM information_schema.columns WHERE table_schema='public' AND table_name='total_loyalty_points' AND column_name='user_id';
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='total_points_rls') THEN
    IF v_type = 'uuid' THEN
      EXECUTE 'CREATE POLICY total_points_rls ON public.total_loyalty_points FOR ALL TO authenticated
        USING (EXISTS (SELECT 1 FROM public.users u WHERE u.user_id = user_id AND u.email = auth.jwt() ->> ''email''))
        WITH CHECK (EXISTS (SELECT 1 FROM public.users u WHERE u.user_id = user_id AND u.email = auth.jwt() ->> ''email''))';
    ELSE
      EXECUTE 'CREATE POLICY total_points_rls ON public.total_loyalty_points FOR ALL TO authenticated
        USING (auth.jwt() ->> ''email'' = user_id)
        WITH CHECK (auth.jwt() ->> ''email'' = user_id)';
    END IF;
  END IF;
END $$;

DO $$
DECLARE v_type text;
BEGIN
  SELECT data_type INTO v_type FROM information_schema.columns WHERE table_schema='public' AND table_name='loyalty_transactions' AND column_name='user_id';
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname='loyalty_tx_rls') THEN
    IF v_type = 'uuid' THEN
      EXECUTE 'CREATE POLICY loyalty_tx_rls ON public.loyalty_transactions FOR ALL TO authenticated
        USING (EXISTS (SELECT 1 FROM public.users u WHERE u.user_id = user_id AND u.email = auth.jwt() ->> ''email''))
        WITH CHECK (EXISTS (SELECT 1 FROM public.users u WHERE u.user_id = user_id AND u.email = auth.jwt() ->> ''email''))';
    ELSE
      EXECUTE 'CREATE POLICY loyalty_tx_rls ON public.loyalty_transactions FOR ALL TO authenticated
        USING (auth.jwt() ->> ''email'' = user_id)
        WITH CHECK (auth.jwt() ->> ''email'' = user_id)';
    END IF;
  END IF;
END $$;

-- Email-based processing function using UUID users when present
CREATE OR REPLACE FUNCTION public.get_or_create_user_by_email(p_email text)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE v_user_id uuid;
BEGIN
  SELECT user_id INTO v_user_id FROM public.users WHERE email = p_email;
  IF v_user_id IS NULL THEN
    INSERT INTO public.users(email, created_at) VALUES (p_email, timezone('utc'::text, now()))
    RETURNING user_id INTO v_user_id;
  END IF;
  RETURN v_user_id;
END;
$$;

CREATE OR REPLACE FUNCTION public.increment_action_and_award_points_by_email(
  p_email text,
  p_action_type text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE v_user_id uuid; v_threshold int4 := 10; v_points_per_threshold int4 := 1; v_new_count int4; v_prev_q int4; v_new_q int4; v_award int4; v_total int4; v_remainder int4;
BEGIN
  v_user_id := public.get_or_create_user_by_email(p_email);
  SELECT COALESCE(threshold_count, v_threshold), COALESCE(points_awarded, v_points_per_threshold)
    INTO v_threshold, v_points_per_threshold
  FROM public.loyalty_thresholds WHERE action_type = p_action_type;

  BEGIN
    INSERT INTO public.action_counter(user_id, action_type, count, created_at, updated_at)
    VALUES (v_user_id, p_action_type, 1, timezone('utc'::text, now()), timezone('utc'::text, now()));
  EXCEPTION WHEN unique_violation THEN
    UPDATE public.action_counter SET count = count + 1, updated_at = timezone('utc'::text, now())
    WHERE user_id = v_user_id AND action_type = p_action_type;
  END;

  SELECT count INTO v_new_count FROM public.action_counter WHERE user_id = v_user_id AND action_type = p_action_type;
  v_prev_q := (GREATEST(v_new_count - 1, 0)) / v_threshold;
  v_new_q := v_new_count / v_threshold;
  v_award := (v_new_q - v_prev_q) * v_points_per_threshold;

  IF v_award > 0 THEN
    INSERT INTO public.loyalty_transactions(user_id, action_type, transaction_type, points, description, created_at)
    VALUES (v_user_id, p_action_type, 'earned', v_award, 'threshold reached', timezone('utc'::text, now()));
    UPDATE public.total_loyalty_points SET total_points = total_points + v_award, updated_at = timezone('utc'::text, now()) WHERE user_id = v_user_id;
    IF NOT FOUND THEN
      INSERT INTO public.total_loyalty_points(user_id, total_points, created_at, updated_at)
      VALUES (v_user_id, v_award, timezone('utc'::text, now()), timezone('utc'::text, now()));
    END IF;
  END IF;

  SELECT COALESCE(total_points, 0) INTO v_total FROM public.total_loyalty_points WHERE user_id = v_user_id;
  v_remainder := v_new_count % v_threshold;
  RETURN jsonb_build_object('user_id', v_user_id, 'email', p_email, 'action_type', p_action_type, 'action_count', v_new_count, 'threshold_count', v_threshold, 'points_awarded', v_award, 'total_points', v_total, 'emails_until_next_point', CASE WHEN v_remainder = 0 THEN v_threshold ELSE v_threshold - v_remainder END);
END;
$$;

GRANT USAGE ON SCHEMA public TO anon, authenticated;
GRANT ALL ON ALL FUNCTIONS IN SCHEMA public TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.user_actions TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE ON public.thresholds TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE ON public.action_counter TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE ON public.loyalty_points_by_action TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE ON public.total_loyalty_points TO anon, authenticated;
GRANT SELECT, INSERT ON public.loyalty_transactions TO anon, authenticated;
