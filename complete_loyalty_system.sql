-- Complete Loyalty System Database Setup
-- This script creates the complete user loyalty system with automatic threshold-based point allocation

-- Enable required extensions
CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- Drop existing tables to ensure clean creation (comment out in production)
DROP TABLE IF EXISTS public.loyalty_transactions CASCADE;
DROP TABLE IF EXISTS public.total_loyalty_points CASCADE;
DROP TABLE IF EXISTS public.action_counter CASCADE;
DROP TABLE IF EXISTS public.loyalty_thresholds CASCADE;
DROP TABLE IF EXISTS public.users CASCADE;

-- 1. Users table with unique user_id generation
CREATE TABLE IF NOT EXISTS public.users (
    user_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email TEXT UNIQUE,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- 2. Action counter table to track user actions
CREATE TABLE IF NOT EXISTS public.action_counter (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES public.users(user_id) ON DELETE CASCADE,
    action_type TEXT NOT NULL, -- 'email_sent', 'app_open', etc.
    count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW(),
    UNIQUE(user_id, action_type)
);

-- 3. Total loyalty points table
CREATE TABLE IF NOT EXISTS public.total_loyalty_points (
    user_id UUID PRIMARY KEY REFERENCES public.users(user_id) ON DELETE CASCADE,
    total_points INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- 4. Loyalty transactions table
CREATE TABLE IF NOT EXISTS public.loyalty_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES public.users(user_id) ON DELETE CASCADE,
    action_type TEXT NOT NULL,
    transaction_type TEXT NOT NULL DEFAULT 'earned', -- 'earned', 'redeemed'
    points INTEGER NOT NULL,
    description TEXT,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- 5. Threshold configuration table
CREATE TABLE IF NOT EXISTS public.loyalty_thresholds (
    action_type TEXT PRIMARY KEY,
    threshold_count INTEGER NOT NULL DEFAULT 10, -- Number of actions needed
    points_awarded INTEGER NOT NULL DEFAULT 1, -- Points awarded when threshold is met
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- Insert default threshold for email actions
INSERT INTO public.loyalty_thresholds (action_type, threshold_count, points_awarded, created_at, updated_at)
VALUES ('email_sent', 10, 1, NOW(), NOW())
ON CONFLICT (action_type) DO UPDATE SET
    threshold_count = EXCLUDED.threshold_count,
    points_awarded = EXCLUDED.points_awarded,
    updated_at = NOW();

-- Create indexes for better performance
CREATE INDEX IF NOT EXISTS idx_action_counter_user_id ON public.action_counter(user_id);
CREATE INDEX IF NOT EXISTS idx_action_counter_action_type ON public.action_counter(action_type);
CREATE INDEX IF NOT EXISTS idx_loyalty_transactions_user_id ON public.loyalty_transactions(user_id);
CREATE INDEX IF NOT EXISTS idx_loyalty_transactions_created_at ON public.loyalty_transactions(created_at DESC);

-- Function to get or create user by email
CREATE OR REPLACE FUNCTION public.get_or_create_user(p_email TEXT)
RETURNS UUID
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE
    v_user_id UUID;
BEGIN
    -- Try to get existing user
    SELECT user_id INTO v_user_id 
    FROM public.users 
    WHERE email = p_email 
    LIMIT 1;
    
    -- If user doesn't exist, create one
    IF v_user_id IS NULL THEN
        INSERT INTO public.users (email, created_at, updated_at)
        VALUES (p_email, NOW(), NOW())
        RETURNING user_id INTO v_user_id;
    END IF;
    
    RETURN v_user_id;
END;
$$;

-- Function to increment action count and check threshold
CREATE OR REPLACE FUNCTION public.increment_action_and_check_threshold(
    p_user_id UUID,
    p_action_type TEXT DEFAULT 'email_sent'
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE
    v_new_count INTEGER;
    v_threshold INTEGER;
    v_points_to_award INTEGER;
    v_total_points INTEGER;
    v_points_awarded_this_time INTEGER := 0;
    v_result JSONB;
BEGIN
    -- Get threshold for this action type
    SELECT threshold_count, points_awarded 
    INTO v_threshold, v_points_to_award
    FROM public.loyalty_thresholds 
    WHERE action_type = p_action_type;
    
    -- If no threshold found, use defaults
    IF v_threshold IS NULL THEN
        v_threshold := 10;
        v_points_to_award := 1;
    END IF;
    
    -- Increment action count
    INSERT INTO public.action_counter (user_id, action_type, count, created_at, updated_at)
    VALUES (p_user_id, p_action_type, 1, NOW(), NOW())
    ON CONFLICT (user_id, action_type)
    DO UPDATE SET 
        count = action_counter.count + 1,
        updated_at = NOW()
    RETURNING count INTO v_new_count;
    
    -- Check if threshold boundary was just crossed (award only once per threshold)
    IF (v_new_count % v_threshold) = 0 THEN
        v_points_awarded_this_time := v_points_to_award;
        
        -- Record transaction
        INSERT INTO public.loyalty_transactions (user_id, action_type, transaction_type, points, description, created_at)
        VALUES (p_user_id, p_action_type, 'earned', v_points_awarded_this_time, 
                'Threshold reached at ' || v_new_count || ' for ' || p_action_type, NOW());
        
        -- Update total points atomically
        INSERT INTO public.total_loyalty_points (user_id, total_points, created_at, updated_at)
        VALUES (p_user_id, v_points_awarded_this_time, NOW(), NOW())
        ON CONFLICT (user_id)
        DO UPDATE SET 
            total_points = total_loyalty_points.total_points + v_points_awarded_this_time,
            updated_at = NOW()
        RETURNING total_points INTO v_total_points;
        
        -- Reset action counter (optional - comment out if you want to keep cumulative count)
        -- UPDATE public.action_counter 
        -- SET count = v_new_count % v_threshold 
        -- WHERE user_id = p_user_id AND action_type = p_action_type;
    ELSE
        -- Get current total points
        SELECT COALESCE(total_points, 0) INTO v_total_points
        FROM public.total_loyalty_points 
        WHERE user_id = p_user_id;
    END IF;
    
    -- Return result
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

-- Function to get user loyalty summary
CREATE OR REPLACE FUNCTION public.get_user_loyalty_summary(p_user_id UUID)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE
    v_total_points INTEGER;
    v_email_count INTEGER := 0;
    v_threshold INTEGER := 10;
    v_points_to_award INTEGER := 1;
    v_result JSONB;
BEGIN
    -- Get total loyalty points
    SELECT COALESCE(total_points, 0) INTO v_total_points
    FROM public.total_loyalty_points 
    WHERE user_id = p_user_id;
    
    -- Get email action count
    SELECT COALESCE(count, 0) INTO v_email_count
    FROM public.action_counter 
    WHERE user_id = p_user_id AND action_type = 'email_sent';
    
    -- Get threshold configuration
    SELECT threshold_count, points_awarded 
    INTO v_threshold, v_points_to_award
    FROM public.loyalty_thresholds 
    WHERE action_type = 'email_sent';
    
    -- Build result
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

-- Enable Row Level Security
ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.action_counter ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.total_loyalty_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_transactions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_thresholds ENABLE ROW LEVEL SECURITY;

-- RLS Policies
-- Users can see their own data
CREATE POLICY "Users can view own data" ON public.users
    FOR SELECT USING (email = auth.jwt() ->> 'email');

CREATE POLICY "Users can update own data" ON public.users
    FOR UPDATE USING (email = auth.jwt() ->> 'email');

-- Action counter policies
CREATE POLICY "Users can view own action counts" ON public.action_counter
    FOR SELECT USING (user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email'));

CREATE POLICY "Users can update own action counts" ON public.action_counter
    FOR ALL USING (
        user_id IN (
            SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email'
        )
    );

-- Total loyalty points policies
CREATE POLICY "Users can view own total points" ON public.total_loyalty_points
    FOR SELECT USING (user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email'));

CREATE POLICY "Users can update own total points" ON public.total_loyalty_points
    FOR ALL USING (
        user_id IN (
            SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email'
        )
    );

-- Loyalty transactions policies
CREATE POLICY "Users can view own transactions" ON public.loyalty_transactions
    FOR SELECT USING (user_id IN (SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email'));

CREATE POLICY "Users can create own transactions" ON public.loyalty_transactions
    FOR INSERT WITH CHECK (
        user_id IN (
            SELECT user_id FROM public.users WHERE email = auth.jwt() ->> 'email'
        )
    );

-- Threshold policies (read-only for authenticated users)
CREATE POLICY "Authenticated users can view thresholds" ON public.loyalty_thresholds
    FOR SELECT USING (auth.role() = 'authenticated');

-- Grant permissions to authenticated users
GRANT ALL ON public.users TO authenticated;
GRANT ALL ON public.action_counter TO authenticated;
GRANT ALL ON public.total_loyalty_points TO authenticated;
GRANT ALL ON public.loyalty_transactions TO authenticated;
GRANT SELECT ON public.loyalty_thresholds TO authenticated;

-- Grant execute permissions on functions
GRANT EXECUTE ON FUNCTION public.get_or_create_user TO authenticated;
GRANT EXECUTE ON FUNCTION public.increment_action_and_check_threshold TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_user_loyalty_summary TO authenticated;

-- Test queries (comment these out in production)
-- SELECT get_or_create_user('test@example.com');
-- SELECT increment_action_and_check_threshold((SELECT user_id FROM users WHERE email = 'test@example.com'), 'email_sent');
-- SELECT get_user_loyalty_summary((SELECT user_id FROM users WHERE email = 'test@example.com'));
