-- Setup script for action_counter table to track email counts
-- This script ensures the table has the right structure and constraints

-- 1. Check current table structure
SELECT column_name, data_type, is_nullable, column_default 
FROM information_schema.columns 
WHERE table_name = 'action_counter' AND table_schema = 'public'
ORDER BY ordinal_position;

-- 2. Add unique constraint if it doesn't exist (important for UPSERT)
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint 
        WHERE conname = 'action_counter_user_action_unique'
    ) THEN
        ALTER TABLE public.action_counter 
        ADD CONSTRAINT action_counter_user_action_unique 
        UNIQUE (user_id, action_id);
    END IF;
END $$;

-- 3. Create index for better performance if it doesn't exist
CREATE INDEX IF NOT EXISTS idx_action_counter_user_action 
ON public.action_counter (user_id, action_id);

-- 4. Function to increment email count safely
CREATE OR REPLACE FUNCTION increment_email_count(p_user_id TEXT)
RETURNS INTEGER
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE
    current_count INTEGER;
BEGIN
    -- Try to update existing record first
    UPDATE public.action_counter 
    SET count = count + 1, 
        created_at = NOW()
    WHERE user_id = p_user_id AND action_id = 1  -- Assuming action_id = 1 is for email_sent
    RETURNING count INTO current_count;
    
    -- If no record was updated, insert a new one
    IF NOT FOUND THEN
        INSERT INTO public.action_counter (user_id, action_id, count, created_at)
        VALUES (p_user_id, 1, 1, NOW())
        RETURNING count INTO current_count;
    END IF;
    
    RETURN current_count;
END;
$$;

-- 5. Grant permissions
GRANT EXECUTE ON FUNCTION increment_email_count TO authenticated;
GRANT EXECUTE ON FUNCTION increment_email_count TO anon;

-- 6. Test the function
-- SELECT increment_email_count('test@example.com');

-- 7. View current email counts
SELECT user_id, count, created_at 
FROM public.action_counter 
WHERE action_id = 1  -- Email action
ORDER BY created_at DESC;
