CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE IF NOT EXISTS public.user_actions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id text NOT NULL,
  action_type text NOT NULL,
  action_data jsonb DEFAULT '{}'::jsonb,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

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
DECLARE
  v_user_id uuid;
  v_threshold int4;
  v_points_per_threshold int4;
  v_new_count int4;
  v_prev_count int4;
  v_prev_q int4;
  v_new_q int4;
  v_award int4;
  v_total int4;
  v_remainder int4;
BEGIN
  v_user_id := public.get_or_create_user_by_email(p_email);

  SELECT threshold_count, COALESCE(points_awarded, 1)
  INTO v_threshold, v_points_per_threshold
  FROM public.loyalty_thresholds
  WHERE action_type = p_action_type;

  IF v_threshold IS NULL THEN
    INSERT INTO public.loyalty_thresholds(action_type, threshold_count, points_awarded, created_at, updated_at)
    VALUES (p_action_type, 10, 1, timezone('utc'::text, now()), timezone('utc'::text, now()))
    ON CONFLICT (action_type) DO UPDATE SET threshold_count = EXCLUDED.threshold_count, points_awarded = EXCLUDED.points_awarded;
    SELECT threshold_count, COALESCE(points_awarded, 1)
    INTO v_threshold, v_points_per_threshold
    FROM public.loyalty_thresholds
    WHERE action_type = p_action_type;
  END IF;

  BEGIN
    INSERT INTO public.action_counter(user_id, action_type, count, created_at, updated_at)
    VALUES (v_user_id, p_action_type, 1, timezone('utc'::text, now()), timezone('utc'::text, now()));
  EXCEPTION WHEN unique_violation THEN
    UPDATE public.action_counter
    SET count = count + 1, updated_at = timezone('utc'::text, now())
    WHERE user_id = v_user_id AND action_type = p_action_type;
  END;

  SELECT count INTO v_new_count FROM public.action_counter WHERE user_id = v_user_id AND action_type = p_action_type;
  v_prev_count := GREATEST(v_new_count - 1, 0);
  v_prev_q := v_prev_count / v_threshold;
  v_new_q := v_new_count / v_threshold;
  v_award := (v_new_q - v_prev_q) * v_points_per_threshold;

  IF v_award > 0 THEN
    INSERT INTO public.loyalty_transactions(user_id, action_type, transaction_type, points, description, created_at)
    VALUES (v_user_id, p_action_type, 'earned', v_award, 'threshold reached', timezone('utc'::text, now()));

    UPDATE public.total_loyalty_points
    SET total_points = total_points + v_award, updated_at = timezone('utc'::text, now())
    WHERE user_id = v_user_id;
    IF NOT FOUND THEN
      INSERT INTO public.total_loyalty_points(user_id, total_points, created_at, updated_at)
      VALUES (v_user_id, v_award, timezone('utc'::text, now()), timezone('utc'::text, now()));
    END IF;
  END IF;

  SELECT COALESCE(total_points, 0) INTO v_total FROM public.total_loyalty_points WHERE user_id = v_user_id;
  v_remainder := v_new_count % v_threshold;

  RETURN jsonb_build_object(
    'user_id', v_user_id,
    'email', p_email,
    'action_type', p_action_type,
    'action_count', v_new_count,
    'threshold_count', v_threshold,
    'points_per_threshold', v_points_per_threshold,
    'points_awarded', v_award,
    'total_points', v_total,
    'emails_until_next_point', CASE WHEN v_remainder = 0 THEN v_threshold ELSE v_threshold - v_remainder END
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.get_user_loyalty_summary_by_email(p_email text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE
  v_user_id uuid;
  v_total int4 := 0;
  v_count int4 := 0;
  v_threshold int4 := 10;
  v_points_per_threshold int4 := 1;
  v_remainder int4 := 0;
BEGIN
  v_user_id := public.get_or_create_user_by_email(p_email);
  SELECT COALESCE(total_points, 0) INTO v_total FROM public.total_loyalty_points WHERE user_id = v_user_id;
  SELECT COALESCE(count, 0) INTO v_count FROM public.action_counter WHERE user_id = v_user_id AND action_type = 'email_sent';
  SELECT COALESCE(threshold_count, 10), COALESCE(points_awarded, 1) INTO v_threshold, v_points_per_threshold FROM public.loyalty_thresholds WHERE action_type = 'email_sent';
  v_remainder := v_count % v_threshold;
  RETURN jsonb_build_object(
    'total_points', v_total,
    'email_count', v_count,
    'email_threshold', v_threshold,
    'email_points_earned', (v_count / v_threshold) * v_points_per_threshold,
    'emails_until_next_point', CASE WHEN v_remainder = 0 THEN v_threshold ELSE v_threshold - v_remainder END
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.trigger_process_user_action()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
BEGIN
  PERFORM public.increment_action_and_award_points_by_email(NEW.user_id, NEW.action_type);
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_user_actions_process ON public.user_actions;
CREATE TRIGGER trg_user_actions_process
AFTER INSERT ON public.user_actions
FOR EACH ROW
EXECUTE FUNCTION public.trigger_process_user_action();

ALTER TABLE public.user_actions ENABLE ROW LEVEL SECURITY;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'user_actions_auth_all') THEN
    CREATE POLICY user_actions_auth_all ON public.user_actions FOR ALL TO authenticated USING (auth.jwt() ->> 'email' = user_id) WITH CHECK (auth.jwt() ->> 'email' = user_id);
  END IF;
END $$;

ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'users_auth_all') THEN
    CREATE POLICY users_auth_all ON public.users FOR ALL TO authenticated USING (true) WITH CHECK (true);
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'ac_select_auth') THEN
    CREATE POLICY ac_select_auth ON public.action_counter FOR SELECT TO authenticated USING (
      EXISTS (
        SELECT 1 FROM public.users u WHERE u.user_id = action_counter.user_id AND u.email = auth.jwt() ->> 'email'
      )
    );
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'ac_write_auth') THEN
    CREATE POLICY ac_write_auth ON public.action_counter FOR INSERT TO authenticated WITH CHECK (true);
    CREATE POLICY ac_update_auth ON public.action_counter FOR UPDATE TO authenticated USING (true) WITH CHECK (true);
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'tlp_select_auth') THEN
    CREATE POLICY tlp_select_auth ON public.total_loyalty_points FOR SELECT TO authenticated USING (
      EXISTS (
        SELECT 1 FROM public.users u WHERE u.user_id = total_loyalty_points.user_id AND u.email = auth.jwt() ->> 'email'
      )
    );
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'tlp_write_auth') THEN
    CREATE POLICY tlp_write_auth ON public.total_loyalty_points FOR INSERT TO authenticated WITH CHECK (true);
    CREATE POLICY tlp_update_auth ON public.total_loyalty_points FOR UPDATE TO authenticated USING (true) WITH CHECK (true);
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'ltx_select_auth') THEN
    CREATE POLICY ltx_select_auth ON public.loyalty_transactions FOR SELECT TO authenticated USING (
      EXISTS (
        SELECT 1 FROM public.users u WHERE u.user_id = loyalty_transactions.user_id AND u.email = auth.jwt() ->> 'email'
      )
    );
  END IF;
END $$;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policy WHERE polname = 'ltx_insert_auth') THEN
    CREATE POLICY ltx_insert_auth ON public.loyalty_transactions FOR INSERT TO authenticated WITH CHECK (true);
  END IF;
END $$;

GRANT USAGE ON SCHEMA public TO anon, authenticated;
GRANT ALL ON ALL FUNCTIONS IN SCHEMA public TO anon, authenticated;
GRANT SELECT, INSERT ON public.user_actions TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.get_or_create_user_by_email(text) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.increment_action_and_award_points_by_email(text, text) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.get_user_loyalty_summary_by_email(text) TO anon, authenticated;

INSERT INTO public.loyalty_thresholds(action_type, threshold_count, points_awarded, created_at, updated_at)
VALUES ('email_sent', 10, 1, timezone('utc'::text, now()), timezone('utc'::text, now()))
ON CONFLICT (action_type) DO UPDATE SET threshold_count = EXCLUDED.threshold_count, points_awarded = EXCLUDED.points_awarded, updated_at = EXCLUDED.updated_at;

ALTER TABLE public.action_counter ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.total_loyalty_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_transactions ENABLE ROW LEVEL SECURITY;
