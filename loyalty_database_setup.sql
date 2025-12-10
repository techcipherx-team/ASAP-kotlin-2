-- ========================================
-- Complete Loyalty Program Database Setup
-- ========================================

-- 1. Create users table
CREATE TABLE IF NOT EXISTS public.users (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  name text NOT NULL,
  email text NOT NULL UNIQUE,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- 2. Create user_actions table
CREATE TABLE IF NOT EXISTS public.user_actions (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  action_type text NOT NULL,
  action_data jsonb DEFAULT '{}'::jsonb,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- 3. Create loyalty_actions table (actions that can earn points)
CREATE TABLE IF NOT EXISTS public.loyalty_actions (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  action_name text NOT NULL UNIQUE,
  description text,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- 4. Create thresholds table
CREATE TABLE IF NOT EXISTS public.thresholds (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  action_id uuid NOT NULL REFERENCES loyalty_actions(id),
  threshold_value integer NOT NULL,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- 5. Create counter_table (track action counts per user)
CREATE TABLE IF NOT EXISTS public.counter_table (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  action_id uuid NOT NULL REFERENCES loyalty_actions(id),
  count integer NOT NULL DEFAULT 0,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  UNIQUE(user_id, action_id)
);

-- 6. Create total_loyalty_points table
CREATE TABLE IF NOT EXISTS public.total_loyalty_points (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL UNIQUE,
  total_points integer NOT NULL DEFAULT 0,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- 7. Create loyalty_points_by_action table
CREATE TABLE IF NOT EXISTS public.loyalty_points_by_action (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  action_id uuid NOT NULL REFERENCES loyalty_actions(id),
  loyalty_points integer NOT NULL DEFAULT 0,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  updated_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL,
  UNIQUE(user_id, action_id)
);

-- 8. Create loyalty_transactions table
CREATE TABLE IF NOT EXISTS public.loyalty_transactions (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  transaction_type text NOT NULL CHECK (transaction_type IN ('credit', 'debit')),
  reason text,
  action_id uuid REFERENCES loyalty_actions(id),
  points_used integer NOT NULL,
  created_at timestamptz DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- ========================================
-- Insert initial data
-- ========================================

-- Insert email action
INSERT INTO public.loyalty_actions (id, action_name, description) 
VALUES (
  gen_random_uuid(),
  'email_sent',
  'Sending an email through the app'
) ON CONFLICT (action_name) DO NOTHING;

-- Insert threshold for email action (10 emails = 1 point)
INSERT INTO public.thresholds (action_id, threshold_value)
SELECT la.id, 10
FROM public.loyalty_actions la
WHERE la.action_name = 'email_sent'
ON CONFLICT DO NOTHING;

-- ========================================
-- Create indexes for better performance
-- ========================================

-- Users table indexes
CREATE INDEX IF NOT EXISTS idx_users_email ON public.users(email);
CREATE INDEX IF NOT EXISTS idx_users_created_at ON public.users(created_at);

-- User_actions table indexes
CREATE INDEX IF NOT EXISTS idx_user_actions_user_id ON public.user_actions(user_id);
CREATE INDEX IF NOT EXISTS idx_user_actions_action_type ON public.user_actions(action_type);
CREATE INDEX IF NOT EXISTS idx_user_actions_created_at ON public.user_actions(created_at);

-- Loyalty actions indexes
CREATE INDEX IF NOT EXISTS idx_loyalty_actions_name ON public.loyalty_actions(action_name);

-- Thresholds indexes
CREATE INDEX IF NOT EXISTS idx_thresholds_action_id ON public.thresholds(action_id);

-- Counter table indexes
CREATE INDEX IF NOT EXISTS idx_counter_table_user_id ON public.counter_table(user_id);
CREATE INDEX IF NOT EXISTS idx_counter_table_action_id ON public.counter_table(action_id);
CREATE INDEX IF NOT EXISTS idx_counter_table_user_action ON public.counter_table(user_id, action_id);

-- Total loyalty points indexes
CREATE INDEX IF NOT EXISTS idx_total_loyalty_points_user_id ON public.total_loyalty_points(user_id);

-- Loyalty points by action indexes
CREATE INDEX IF NOT EXISTS idx_loyalty_points_by_user ON public.loyalty_points_by_action(user_id);
CREATE INDEX IF NOT EXISTS idx_loyalty_points_by_action ON public.loyalty_points_by_action(action_id);
CREATE INDEX IF NOT EXISTS idx_loyalty_points_by_user_action ON public.loyalty_points_by_action(user_id, action_id);

-- Loyalty transactions indexes
CREATE INDEX IF NOT EXISTS idx_loyalty_transactions_user_id ON public.loyalty_transactions(user_id);
CREATE INDEX IF NOT EXISTS idx_loyalty_transactions_created_at ON public.loyalty_transactions(created_at);

-- ========================================
-- Grant permissions
-- ========================================

-- Users table permissions
GRANT ALL ON public.users TO anon;
GRANT ALL ON public.users TO authenticated;

-- User_actions table permissions
GRANT ALL ON public.user_actions TO anon;
GRANT ALL ON public.user_actions TO authenticated;

-- Loyalty actions permissions
GRANT ALL ON public.loyalty_actions TO anon;
GRANT ALL ON public.loyalty_actions TO authenticated;

-- Thresholds permissions
GRANT ALL ON public.thresholds TO anon;
GRANT ALL ON public.thresholds TO authenticated;

-- Counter table permissions
GRANT ALL ON public.counter_table TO anon;
GRANT ALL ON public.counter_table TO authenticated;

-- Total loyalty points permissions
GRANT ALL ON public.total_loyalty_points TO anon;
GRANT ALL ON public.total_loyalty_points TO authenticated;

-- Loyalty points by action permissions
GRANT ALL ON public.loyalty_points_by_action TO anon;
GRANT ALL ON public.loyalty_points_by_action TO authenticated;

-- Loyalty transactions permissions
GRANT ALL ON public.loyalty_transactions TO anon;
GRANT ALL ON public.loyalty_transactions TO authenticated;

-- ========================================
-- Create trigger for updated_at timestamp
-- ========================================
CREATE OR REPLACE FUNCTION update_updated_at_column()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = timezone('utc'::text, now());
    RETURN NEW;
END;
$$ language 'plpgsql';

-- Apply trigger to users table
DROP TRIGGER IF EXISTS update_users_updated_at ON public.users;
CREATE TRIGGER update_users_updated_at
    BEFORE UPDATE ON public.users
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();

-- Apply trigger to counter_table
DROP TRIGGER IF EXISTS update_counter_table_updated_at ON public.counter_table;
CREATE TRIGGER update_counter_table_updated_at
    BEFORE UPDATE ON public.counter_table
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();

-- Apply trigger to total_loyalty_points
DROP TRIGGER IF EXISTS update_total_loyalty_points_updated_at ON public.total_loyalty_points;
CREATE TRIGGER update_total_loyalty_points_updated_at
    BEFORE UPDATE ON public.total_loyalty_points
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();

-- Apply trigger to loyalty_points_by_action
DROP TRIGGER IF EXISTS update_loyalty_points_by_action_updated_at ON public.loyalty_points_by_action;
CREATE TRIGGER update_loyalty_points_by_action_updated_at
    BEFORE UPDATE ON public.loyalty_points_by_action
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();

-- ========================================
-- Enable Row Level Security (RLS)
-- ========================================

-- Enable RLS on all tables
ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.thresholds ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.counter_table ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.total_loyalty_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_points_by_action ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.loyalty_transactions ENABLE ROW LEVEL SECURITY;

-- Create RLS policies (drop existing first to avoid conflicts)

-- Users table policies
DROP POLICY IF EXISTS "Users can view own data" ON public.users;
DROP POLICY IF EXISTS "Users can insert own data" ON public.users;
DROP POLICY IF EXISTS "Users can update own data" ON public.users;

CREATE POLICY "Users can view own data" ON public.users
    FOR SELECT USING (auth.uid()::text = email::text);

CREATE POLICY "Users can insert own data" ON public.users
    FOR INSERT WITH CHECK (auth.uid()::text = email::text);

CREATE POLICY "Users can update own data" ON public.users
    FOR UPDATE USING (auth.uid()::text = email::text);

-- User actions policies
DROP POLICY IF EXISTS "Users can view own actions" ON public.user_actions;
DROP POLICY IF EXISTS "Users can insert own actions" ON public.user_actions;

CREATE POLICY "Users can view own actions" ON public.user_actions
    FOR SELECT USING (auth.uid()::text = user_id::text);

CREATE POLICY "Users can insert own actions" ON public.user_actions
    FOR INSERT WITH CHECK (auth.uid()::text = user_id::text);

-- Loyalty actions policies
DROP POLICY IF EXISTS "Everyone can view loyalty actions" ON public.loyalty_actions;

CREATE POLICY "Everyone can view loyalty actions" ON public.loyalty_actions
    FOR SELECT USING (true);

-- Thresholds policies
DROP POLICY IF EXISTS "Everyone can view thresholds" ON public.thresholds;

CREATE POLICY "Everyone can view thresholds" ON public.thresholds
    FOR SELECT USING (true);

-- Counter table policies
DROP POLICY IF EXISTS "Users can view own counters" ON public.counter_table;
DROP POLICY IF EXISTS "Users can manage own counters" ON public.counter_table;

CREATE POLICY "Users can view own counters" ON public.counter_table
    FOR SELECT USING (auth.uid()::text = user_id::text);

CREATE POLICY "Users can manage own counters" ON public.counter_table
    FOR ALL USING (auth.uid()::text = user_id::text);

-- Total loyalty points policies
DROP POLICY IF EXISTS "Users can view own total points" ON public.total_loyalty_points;
DROP POLICY IF EXISTS "Users can manage own total points" ON public.total_loyalty_points;

CREATE POLICY "Users can view own total points" ON public.total_loyalty_points
    FOR SELECT USING (auth.uid()::text = user_id::text);

CREATE POLICY "Users can manage own total points" ON public.total_loyalty_points
    FOR ALL USING (auth.uid()::text = user_id::text);

-- Loyalty points by action policies
DROP POLICY IF EXISTS "Users can view own action points" ON public.loyalty_points_by_action;
DROP POLICY IF EXISTS "Users can manage own action points" ON public.loyalty_points_by_action;

CREATE POLICY "Users can view own action points" ON public.loyalty_points_by_action
    FOR SELECT USING (auth.uid()::text = user_id::text);

CREATE POLICY "Users can manage own action points" ON public.loyalty_points_by_action
    FOR ALL USING (auth.uid()::text = user_id::text);

-- Loyalty transactions policies
DROP POLICY IF EXISTS "Users can view own transactions" ON public.loyalty_transactions;
DROP POLICY IF EXISTS "Users can insert own transactions" ON public.loyalty_transactions;

CREATE POLICY "Users can view own transactions" ON public.loyalty_transactions
    FOR SELECT USING (auth.uid()::text = user_id::text);

CREATE POLICY "Users can insert own transactions" ON public.loyalty_transactions
    FOR INSERT WITH CHECK (auth.uid()::text = user_id::text);
