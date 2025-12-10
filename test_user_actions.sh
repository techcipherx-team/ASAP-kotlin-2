#!/bin/bash

# Test Supabase connection and create user_actions table if needed

SUPABASE_URL="https://locqywbjjgqsbeewilip.supabase.co"
SUPABASE_ANON_KEY="eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImxvY3F5d2Jqamdxc2JlZXdpbGlwIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NjQzODQ2NTMsImV4cCI6MjA3OTk2MDY1M30.2ygHpYUD78l8QnhGBGD5XQBTp_7REdkIUIO7RcbMFIg"

echo "Testing Supabase connection..."

# Test connection
curl -X GET "$SUPABASE_URL/rest/v1/" \
  -H "apikey: $SUPABASE_ANON_KEY" \
  -H "Authorization: Bearer $SUPABASE_ANON_KEY"

echo -e "\n\nCreating user_actions table..."

# SQL to create the table
SQL='
-- Create user_actions table
create table if not exists public.user_actions (
  id uuid default uuid_generate_v4() primary key,
  user_id text not null,
  action_type text not null,
  action_data jsonb default '"'"'{}'"'"'::jsonb,
  created_at timestamp with time zone default timezone('"'"'utc'"'"'::text, now()) not null
);

-- Enable RLS (Row Level Security) for security
alter table public.user_actions enable row level security;

-- Drop existing policies if they exist
drop policy if exists "Users can view their own actions" on public.user_actions;
drop policy if exists "Users can insert their own actions" on public.user_actions;

-- Create policies to allow users to access their own actions
create policy "Users can view their own actions"
  on public.user_actions for select
  using (auth.uid()::text = user_id);

create policy "Users can insert their own actions"
  on public.user_actions for insert
  with check (auth.uid()::text = user_id);

-- Create an index for faster lookups
create index if not exists idx_user_actions_user_id on public.user_actions(user_id);
create index if not exists idx_user_actions_created_at on public.user_actions(created_at);

-- Grant necessary permissions
grant usage on schema public to anon, authenticated;
grant all on public.user_actions to anon, authenticated;
'

# Execute SQL
curl -X POST "$SUPABASE_URL/rest/v1/rpc/sql" \
  -H "apikey: $SUPABASE_ANON_KEY" \
  -H "Authorization: Bearer $SUPABASE_ANON_KEY" \
  -H "Content-Type: application/json" \
  -d "{\"query\": \"$SQL\"}"

echo -e "\n\nTesting user_actions table access..."

# Test table access
curl -X GET "$SUPABASE_URL/rest/v1/user_actions?select=count" \
  -H "apikey: $SUPABASE_ANON_KEY" \
  -H "Authorization: Bearer $SUPABASE_ANON_KEY"
