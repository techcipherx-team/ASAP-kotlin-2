# Manual Setup Instructions for User Actions Tracking

## Step 1: Create the necessary tables in Supabase

1. Go to your Supabase dashboard: https://app.supabase.com
2. Select your project (locqywbjjgqsbeewilip)
3. Go to the SQL Editor (from the left menu)
4. Click "New query" and paste the SQL from `create_tables_simple.sql` file:

```sql
-- ========================================
-- Create all necessary tables for the app (Simple Version)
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

-- ========================================
-- Grant permissions
-- ========================================
-- Users table permissions
GRANT ALL ON public.users TO anon;
GRANT ALL ON public.users TO authenticated;

-- User_actions table permissions
GRANT ALL ON public.user_actions TO anon;
GRANT ALL ON public.user_actions TO authenticated;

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
```

5. Click "Run" to execute the SQL
6. Verify the tables were created by checking the "Table Editor" in the left menu

## Step 2: Test the Implementation

1. Make sure you're signed in to the app
2. Send an email to test the tracking
3. Check the Loyalty page to see the action count
4. Check both tables in Supabase to see the recorded data

## Step 3: Debugging

If it's still not working, check the Android Logcat for these tags:
- `SupabaseManager` - Shows API calls and responses
- `EmailService` - Shows email tracking attempts
- `LoyaltyActivity` - Shows data loading attempts

## Common Issues and Solutions

### Issue 1: "Table not created" error
**Solution**: Run the SQL script in Step 1

### Issue 2: "Unable to load" error
**Solution**: 
- Check if user is signed in
- Check Logcat for detailed error messages
- Ensure tables exist in Supabase

### Issue 3: Users not being saved to users table
**Solution**:
- Check if the users table exists
- Check RLS policies
- Check Logcat for upsertUser errors

### Issue 4: Actions not being tracked
**Solution**:
- Check if the user_actions table exists
- Check if user is authenticated
- Check Logcat for trackAction errors

## Important Notes

1. **Both tables must be created** - `users` and `user_actions`
2. **RLS policies must be configured** - Without proper policies, the app can't access the tables
3. **User must be authenticated** - All operations require a valid access token
4. **Check Logcat** - All errors are logged with detailed messages
