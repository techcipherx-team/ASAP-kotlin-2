-- Complete Loyalty System - Final Clean Version
-- Creates user management with automatic threshold-based loyalty points

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Drop existing tables for clean setup
DROP TABLE IF EXISTS public.loyalty_transactions CASCADE;
DROP TABLE IF EXISTS public.total_loyalty_points CASCADE;
DROP TABLE IF EXISTS public.action_counter CASCADE;
DROP TABLE IF EXISTS public.users CASCADE;

-- Drop existing functions
DROP FUNCTION IF EXISTS public.increment_action_and_check_threshold(UUID, TEXT) CASCADE;
DROP FUNCTION IF EXISTS public.get_user_loyalty_summary(UUID) CASCADE;
DROP FUNCTION IF EXISTS public.get_or_create_user(TEXT) CASCADE;

-- 1. Users table - each user gets unique UUID
CREATE TABLE public.users (
    user_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email TEXT UNIQUE NOT NULL,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- 2. Action counter - tracks actions per user
CREATE TABLE public.action_counter (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES public.users(user_id) ON DELETE CASCADE,
    action_type TEXT NOT NULL DEFAULT 'email_sent',
    count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW(),
    UNIQUE(user_id, action_type)
);

-- 3. Total loyalty points - cumulative points per user
CREATE TABLE public.total_loyalty_points (
    user_id UUID PRIMARY KEY REFERENCES public.users(user_id) ON DELETE CASCADE,
    total_points INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- 4. Loyalty transactions - record of all point awards
CREATE TABLE public.loyalty_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES public.users(user_id) ON DELETE CASCADE,
    action_type TEXT NOT NULL,
    transaction_type TEXT NOT NULL DEFAULT 'earned',
    points INTEGER NOT NULL,
    description TEXT,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- Create indexes for performance
CREATE INDEX idx_action_counter_user_id ON public.action_counter(user_id);
CREATE INDEX idx_action_counter_action_type ON public.action_counter(action_type);
CREATE INDEX idx_loyalty_transactions_user_id ON public.loyalty_transactions(user_id);
CREATE INDEX idx_total_loyalty_points_user_id ON public.total_loyalty_points(user_id);

-- Function 1: Get or create user by email
CREATE OR REPLACE FUNCTION public.get_or_create_user(p_email TEXT)
RETURNS UUID AS $$
DECLARE
    v_user_id UUID;
BEGIN
    SELECT user_id INTO v_user_id FROM public.users WHERE email = p_email;
    
    IF v_user_id IS NULL THEN
        INSERT INTO public.users (email) VALUES (p_email)
        RETURNING user_id INTO v_user_id;
    END IF;
    
    RETURN v_user_id;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER;

-- Function 2: Increment action and award points if threshold met
DROP FUNCTION IF EXISTS public.increment_action_and_check_threshold(UUID, TEXT) CASCADE;

CREATE OR REPLACE FUNCTION public.increment_action_and_check_threshold(
    p_user_id UUID,
    p_action_type TEXT
)
RETURNS JSONB AS $$
DECLARE
    v_new_count INTEGER := 0;
    v_threshold INTEGER := 10;
    v_points_to_award INTEGER := 0;
    v_total_points INTEGER := 0;
BEGIN
    -- Step 1: Ensure user exists in total_loyalty_points
    BEGIN
        INSERT INTO public.total_loyalty_points (user_id, total_points, created_at, updated_at)
        VALUES (p_user_id, 0, NOW(), NOW());
    EXCEPTION WHEN unique_violation THEN
        -- User already exists, do nothing
    END;
    
    -- Step 2: Increment action count
    BEGIN
        INSERT INTO public.action_counter (user_id, action_type, count, created_at, updated_at)
        VALUES (p_user_id, p_action_type, 1, NOW(), NOW());
    EXCEPTION WHEN unique_violation THEN
        UPDATE public.action_counter 
        SET count = count + 1, updated_at = NOW()
        WHERE user_id = p_user_id AND action_type = p_action_type;
    END;
    
    -- Step 3: Get the new count
    SELECT COALESCE(count, 0) INTO v_new_count
    FROM public.action_counter 
    WHERE user_id = p_user_id AND action_type = p_action_type;
    
    -- Step 4: Check if threshold is met
    IF v_new_count > 0 AND v_new_count % v_threshold = 0 THEN
        v_points_to_award := 1;
        
        -- Insert transaction record
        INSERT INTO public.loyalty_transactions (user_id, action_type, transaction_type, points, description)
        VALUES (p_user_id, p_action_type, 'earned', v_points_to_award, 
                'Threshold reached: ' || v_new_count || ' ' || p_action_type || ' actions');
        
        -- Update total points
        UPDATE public.total_loyalty_points 
        SET total_points = total_points + v_points_to_award, updated_at = NOW()
        WHERE user_id = p_user_id;
    END IF;
    
    -- Step 5: Get current total points
    SELECT COALESCE(total_points, 0) INTO v_total_points
    FROM public.total_loyalty_points WHERE user_id = p_user_id;
    
    -- Return result as JSONB
    RETURN jsonb_build_object(
        'action_count', v_new_count,
        'threshold_value', v_threshold,
        'points_awarded', v_points_to_award,
        'total_points', v_total_points,
        'threshold_met', (v_new_count % v_threshold = 0)
    );
END;
$$ LANGUAGE plpgsql SECURITY DEFINER;

-- Function 3: Get user loyalty summary
CREATE OR REPLACE FUNCTION public.get_user_loyalty_summary(p_user_id UUID)
RETURNS TABLE(
    total_points INTEGER,
    email_count INTEGER,
    email_threshold INTEGER,
    email_points_earned INTEGER,
    emails_until_next_point INTEGER
) AS $$
DECLARE
    v_total_points INTEGER;
    v_email_count INTEGER;
    v_threshold INTEGER := 10;
BEGIN
    -- Get total points
    SELECT COALESCE(total_points, 0) INTO v_total_points
    FROM public.total_loyalty_points WHERE user_id = p_user_id;
    
    -- Get email count
    SELECT COALESCE(count, 0) INTO v_email_count
    FROM public.action_counter 
    WHERE user_id = p_user_id AND action_type = 'email_sent';
    
    RETURN QUERY SELECT 
        v_total_points,
        v_email_count,
        v_threshold,
        (v_email_count / v_threshold),
        (v_threshold - (v_email_count % v_threshold));
END;
$$ LANGUAGE plpgsql SECURITY DEFINER;

-- Enable RLS
ALTER TABLE public.users DISABLE ROW LEVEL SECURITY;
ALTER TABLE public.action_counter DISABLE ROW LEVEL SECURITY;
ALTER TABLE public.total_loyalty_points DISABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_transactions DISABLE ROW LEVEL SECURITY;

-- Grant table permissions explicitly
GRANT USAGE ON SCHEMA public TO anon, authenticated;
GRANT ALL ON ALL TABLES IN SCHEMA public TO anon, authenticated;
GRANT ALL ON ALL SEQUENCES IN SCHEMA public TO anon, authenticated;
GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO anon, authenticated;

-- Specific table grants
GRANT SELECT, INSERT, UPDATE, DELETE ON public.users TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.action_counter TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.total_loyalty_points TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.loyalty_transactions TO anon, authenticated;

-- Function grants
GRANT EXECUTE ON FUNCTION public.get_or_create_user(TEXT) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.increment_action_and_check_threshold(UUID, TEXT) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.get_user_loyalty_summary(UUID) TO anon, authenticated;

-- Test data (optional - comment out in production)
-- SELECT get_or_create_user('test@example.com');
-- SELECT * FROM increment_action_and_check_threshold((SELECT user_id FROM users LIMIT 1), 'email_sent');
-- SELECT * FROM get_user_loyalty_summary((SELECT user_id FROM users LIMIT 1));
