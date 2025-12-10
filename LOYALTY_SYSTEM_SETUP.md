# Loyalty System Setup Guide

## Overview
The loyalty system allows users to earn points based on their actions in the app. Currently implemented for email sending, with a threshold of 10 emails = 1 loyalty point.

## Database Setup

### 1. Run the SQL Script
Execute the `loyalty_database_setup.sql` script in your Supabase dashboard:

1. Go to your Supabase dashboard
2. Navigate to **SQL Editor**
3. Copy and paste the entire content of `loyalty_database_setup.sql`
4. Click **Run** to execute the script

### Tables Created:
- `users` - User profile information
- `user_actions` - Tracks all user actions
- `loyalty_actions` - Defines actions that can earn points
- `thresholds` - Threshold values for each action (e.g., 10 emails = 1 point)
- `counter_table` - Counts actions per user
- `total_loyalty_points` - Total points per user
- `loyalty_points_by_action` - Points earned per action type
- `loyalty_transactions` - Transaction history

## How It Works

### Email Loyalty Flow:
1. **Action Tracking**: When user sends an email, call `SupabaseManager.trackAction("email_sent")`
2. **Counter Update**: System increments the email counter for the user
3. **Threshold Check**: If counter reaches threshold (10), award 1 loyalty point
4. **Transaction Record**: Create a credit transaction in `loyalty_transactions`
5. **Points Update**: Update both total and action-specific points

### Key Methods in SupabaseManager:

#### `trackAction(actionType: String)`
- Main method to track any user action
- Automatically processes loyalty points
- Returns `Result<Unit>`

#### `getUserLoyaltyStats(userId: String)`
- Returns `UserLoyaltyStats` with:
  - `totalPoints`: Overall loyalty points
  - `emailPoints`: Points from emails specifically
  - `emailCount`: Total emails sent
  - `emailThreshold`: Emails needed per point (default: 10)
  - `emailsUntilNextPoint`: Emails needed for next point

#### `getLoyaltyTransactions(userId: String, limit: Int)`
- Returns recent loyalty transactions
- Includes credits (earned points) and debits (spent points)

## Testing the System

### Using the Test Button:
1. Launch the app and sign in
2. Navigate to the Loyalty Rewards screen
3. Click "Simulate Sending Email" button
4. Each click simulates sending one email
5. Watch the progress bar and points update in real-time

### Expected Behavior:
- **1-9 emails**: Progress bar fills, no points awarded yet
- **10 emails**: 1 point awarded, progress bar resets
- **11-19 emails**: Progress fills again
- **20 emails**: Second point awarded

## UI Components

### LoyaltyActivityNew.kt Features:
- **User Profile**: Shows name and email
- **Total Points**: Displays overall loyalty points with level badge
- **Email Progress**: Shows emails sent, points from emails, and progress to next point
- **Recent Activity**: Lists recent loyalty transactions
- **Test Button**: Simulates email sending for testing
- **Refresh Button**: Reloads all data

### Progress Calculation:
```
emailsUntilNextPoint = threshold - (currentCount % threshold)
```

## Adding New Actions

To add new loyalty actions (e.g., "profile_update", "referral"):

1. **Add to Database**:
```sql
INSERT INTO public.loyalty_actions (action_name, description) 
VALUES ('profile_update', 'Updating user profile');

INSERT INTO public.thresholds (action_id, threshold_value)
SELECT la.id, 5  -- 5 profile updates = 1 point
FROM public.loyalty_actions la
WHERE la.action_name = 'profile_update';
```

2. **Track in Code**:
```kotlin
SupabaseManager.trackAction("profile_update")
```

## Security Features

### Row Level Security (RLS):
- Users can only access their own data
- Public read access to loyalty actions and thresholds
- All tables have appropriate RLS policies

### Data Privacy:
- User actions are tracked with user_id
- No sensitive data stored in action_data
- All timestamps in UTC

## Troubleshooting

### "Unable to load" errors:
1. Ensure SQL script was executed successfully
2. Check Supabase connection in app
3. Verify user is authenticated
4. Check logs for specific error messages

### Points not updating:
1. Verify threshold is set correctly in `thresholds` table
2. Check `counter_table` for user's current count
3. Look at `loyalty_transactions` for any errors

### Common SQL Issues:
- Make sure all tables exist before running the app
- Verify RLS policies are correctly applied
- Check that indexes are created for performance

## Future Enhancements

### Planned Features:
- **Multiple Action Types**: Profile updates, referrals, social shares
- **Point Redemption**: Spend points on rewards
- **Level System**: Bronze, Silver, Gold levels based on points
- **Streak Bonuses**: Consecutive daily actions
- **Leaderboard**: Compare with other users

### Database Considerations:
- Add `redeemed_rewards` table
- Implement `user_streaks` tracking
- Create `reward_catalog` for redeemable items
- Add `leaderboard` aggregation table

## Monitoring

### Key Metrics to Track:
- Daily active users with loyalty actions
- Points awarded per action type
- Redemption rates (when implemented)
- User progression through levels

### Database Queries for Analytics:
```sql
-- Top users by points
SELECT user_id, total_points 
FROM total_loyalty_points 
ORDER BY total_points DESC 
LIMIT 10;

-- Points awarded by action type
SELECT la.action_name, SUM(lt.points_used) as total_points
FROM loyalty_transactions lt
JOIN loyalty_actions la ON lt.action_id = la.id
WHERE lt.transaction_type = 'credit'
GROUP BY la.action_name;
```

## Support

For issues or questions:
1. Check Android Studio Logcat for error messages
2. Verify Supabase dashboard for table existence
3. Review RLS policies if access is denied
4. Test with the "Simulate Sending Email" button first
