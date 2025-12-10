-- Test script for counter_table functionality
-- Run this in Supabase SQL Editor to verify the table works

-- 1. Check if counter_table exists and has the right structure
SELECT column_name, data_type, is_nullable, column_default 
FROM information_schema.columns 
WHERE table_name = 'counter_table' AND table_schema = 'public'
ORDER BY ordinal_position;

-- 2. Test inserting a new record
INSERT INTO public.counter_table (user_id, action, count)
VALUES ('test@example.com', 'email_sent', 1)
ON CONFLICT (user_id, action) DO NOTHING;

-- 3. Test updating an existing record
INSERT INTO public.counter_table (user_id, action, count)
VALUES ('test@example.com', 'email_sent', 2)
ON CONFLICT (user_id, action) 
DO UPDATE SET 
    count = counter_table.count + 1,
    updated_at = NOW();

-- 4. Check the result
SELECT * FROM public.counter_table 
WHERE user_id = 'test@example.com'
ORDER BY updated_at DESC;

-- 5. Clean up test data
DELETE FROM public.counter_table 
WHERE user_id = 'test@example.com';
