package miner

// PauseWatch halts outgoing watch heartbeats and pauses stall-watchdog ticks.
func (m *Miner) PauseWatch() {
	m.watchPaused.Store(true)
}

// ResumeWatch resumes outgoing watch heartbeats.
func (m *Miner) ResumeWatch() {
	m.watchPaused.Store(false)
}

// IsWatchPaused reports whether watch heartbeats are currently paused.
func (m *Miner) IsWatchPaused() bool {
	return m.watchPaused.Load()
}

// RefreshBadges triggers an immediate BadgeWatcher re-evaluation.
func (m *Miner) RefreshBadges() {
	m.badgeControlMu.Lock()
	bw := m.badgeWatcher
	m.badgeControlMu.Unlock()
	if bw != nil {
		bw.TriggerRefresh()
	}
}

// PinBadgeCampaign pins a specific badge or linked drop campaign (empty resets to Auto)
// and triggers an immediate re-evaluation.
func (m *Miner) PinBadgeCampaign(campaign string) {
	m.badgeControlMu.Lock()
	m.pendingPinCampaign = campaign
	bw := m.badgeWatcher
	m.badgeControlMu.Unlock()
	if bw != nil {
		bw.SetPinnedCampaign(campaign)
		bw.TriggerRefresh()
	}
}

// SetBadgeFilters updates whether global badges and/or in-game drops are enabled
// and triggers an immediate re-evaluation (retiring any filtered-out streamers).
func (m *Miner) SetBadgeFilters(badges, drops bool) {
	m.badgeControlMu.Lock()
	m.badgesEnabled = badges
	m.dropsEnabled = drops
	bw := m.badgeWatcher
	m.badgeControlMu.Unlock()
	if bw != nil {
		bw.SetFilters(badges, drops)
		bw.TriggerRefresh()
	}
}
