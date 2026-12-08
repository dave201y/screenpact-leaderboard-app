drop policy if exists "leaderboard public read" on public.leaderboard_daily;
drop policy if exists "leaderboard users can read own rows" on public.leaderboard_daily;
create policy "leaderboard users can read own rows"
  on public.leaderboard_daily for select using (auth.uid() = user_id);
