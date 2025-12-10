# Simple Loyalty System Setup Guide

## Quick Setup

### 1. Database Setup
Run the `simple_loyalty_database_setup.sql` script in your Supabase dashboard:

1. Go to Supabase dashboard → SQL Editor
2. Copy and paste the entire content of `simple_loyalty_database_setup.sql`
3. Click **Run**

### 2. App Setup
The app is already configured to use the simplified loyalty system.

## How It Works

### Loyalty Points Flow (Simplified)

1. **Threshold Table**: Stores how many actions needed for 1 point
   - Default: 10 emails = 1 loyalty point

2. **Counter Table**: Tracks action counts per user
   - Increments with each email sent

3. **Point Calculation**:
   ```
   quotient = new_count / threshold
   remainder = new_count % threshold
   ```

4. **Awarding Points**:
   - If quotient ≥ 1: User earns quotient loyalty points
   - remainder shows actions needed for next point

5. **Recording Points**:
   - `loyalty_points_by_action`: Points per action type
   - `total_loyalty_points`: Cumulative points

6. **Transaction Log**: All credits/debits recorded

### Testing the System

1. Launch app and sign in
2. Navigate to **Loyalty Rewards** screen
3. Click **"Simulate Sending Email"** button
4. Watch real-time updates:
   - **1-9 clicks**: Progress bar fills, no points yet
   - **10th click**: 1 point awarded, progress resets
   - **20th click**: Second point awarded

### Expected UI Updates

- **Total Points**: Shows overall loyalty points
- **Emails Sent**: Current email count
- **Points from Emails**: Points earned from emails
- **Progress Bar**: Visual progress to next point
- **Recent Activity**: Transaction history

### Database Tables Created

- `users` - User profiles
- `user_actions` - Action tracking
- `threshold` - Action thresholds (10 emails = 1 point)
- `counter_table` - Action counts per user
- `total_loyalty_points` - Total points per user
- `loyalty_points_by_action` - Points per action type
- `loyalty_transactions` - Transaction history

### Key Methods

- `SimpleLoyaltyManager.processEmailAction()` - Process email and award points
- `SimpleLoyaltyManager.getUserLoyaltyStats()` - Get current stats
- `SimpleLoyaltyManager.getLoyaltyTransactions()` - Get transaction history

### Troubleshooting

**"Unable to load" errors:**
1. Ensure SQL script ran successfully
2. Check user is authenticated
3. Verify Supabase connection

**Points not updating:**
1. Check threshold table has email action
2. Verify counter table increments
3. Look at loyalty_transactions for records

**Common issues:**
- Make sure all tables exist
- Check RLS policies are applied
- Verify user authentication

### Adding New Actions

To add other actions (e.g., "profile_update"):

1. Add threshold:
```sql
INSERT INTO public.threshold (action, threshold) 
VALUES ('profile_update', 5);
```

2. Call in code:
```kotlin
// Would need to extend SimpleLoyaltyManager for other actions
```

### Monitoring

Check these tables to monitor the system:
- `counter_table` - Action counts
- `loyalty_transactions` - Point awards
- `total_loyalty_points` - User totals

The simplified system follows your exact flow and should display data properly in the loyalty activity page.
