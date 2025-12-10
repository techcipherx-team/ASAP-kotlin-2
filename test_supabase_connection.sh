#!/bin/bash

# Test basic Supabase connection and create table using REST API

SUPABASE_URL="https://locqywbjjgqsbeewilip.supabase.co"
SUPABASE_ANON_KEY="eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImxvY3F5d2Jqamdxc2JlZXdpbGlwIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NjQzODQ2NTMsImV4cCI6MjA3OTk2MDY1M30.2ygHpYUD78l8QnhGBGD5XQBTp_7REdkIUIO7RcbMFIg"

echo "Testing Supabase connection..."

# Test connection
echo "Testing basic connection..."
curl -X GET "$SUPABASE_URL/rest/v1/" \
  -H "apikey: $SUPABASE_ANON_KEY" \
  -H "Authorization: Bearer $SUPABASE_ANON_KEY" \
  -w "\nHTTP Status: %{http_code}\n"

echo -e "\n\nCreating user_actions table using RPC..."

# Use RPC to execute SQL
SQL='CREATE TABLE IF NOT EXISTS public.user_actions (
  id uuid DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id text NOT NULL,
  action_type text NOT NULL,
  action_data jsonb DEFAULT '\''{}'\''::jsonb,
  created_at timestamptz DEFAULT timezone('\''utc'\''::text, now()) NOT NULL
);'

curl -X POST "$SUPABASE_URL/rest/v1/rpc/exec_sql" \
  -H "apikey: $SUPABASE_ANON_KEY" \
  -H "Authorization: Bearer $SUPABASE_ANON_KEY" \
  -H "Content-Type: application/json" \
  -d "{\"sql\": \"$SQL\"}" \
  -w "\nHTTP Status: %{http_code}\n"

echo -e "\n\nTesting table access..."

# Test if table exists
curl -X GET "$SUPABASE_URL/rest/v1/user_actions?select=count" \
  -H "apikey: $SUPABASE_ANON_KEY" \
  -H "Authorization: Bearer $SUPABASE_ANON_KEY" \
  -w "\nHTTP Status: %{http_code}\n"
