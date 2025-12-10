-- Create the increment_counter function for the counter_table
-- This function will handle UPSERT operations to increment counters

CREATE OR REPLACE FUNCTION increment_counter(p_user_id TEXT, p_action TEXT)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
BEGIN
    -- Insert new record with count = 1 if it doesn't exist
    -- OR increment existing count by 1
    INSERT INTO public.counter_table (user_id, action, count)
    VALUES (p_user_id, p_action, 1)
    ON CONFLICT (user_id, action)
    DO UPDATE SET 
        count = counter_table.count + 1,
        updated_at = NOW();
END;
$$;

-- Grant execute permission to authenticated users
GRANT EXECUTE ON FUNCTION increment_counter TO authenticated;
GRANT EXECUTE ON FUNCTION increment_counter TO anon;
