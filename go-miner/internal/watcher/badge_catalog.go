package watcher

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"sort"
	"strings"
	"time"

	"github.com/Guliveer/twitch-miner-go/internal/model"
)

const (
	defaultDropsCatalogURL  = "https://gist.githubusercontent.com/zarmstrong/72433778ae596815f4c6ff5e1d278cd2/raw/twitch-drops.json"
	defaultBadgesCatalogURL = "https://gist.githubusercontent.com/zarmstrong/d4fc5f87e2a5258a28421f7fdb8037d6/raw/twitch-badges.json"
	maxCatalogBytes         = 4 << 20
)

type badgeCampaign struct {
	ID, Name, GameName, GameSlug string
	BadgeImageURL                string
	BadgeImageURLs               map[string]string
	AccountLinkURL               string
	StartsAt, EndsAt             time.Time
	AllChannels                  bool
	IsInGameDrop                 bool
	IsLinked                     bool
	HasAmbiguousDrops            bool
	Channels                     []string
	BadgeNames                   []string
	WatchTimes                   map[string]time.Duration
	// StepMinutes is each tier's own length (this tier's required minutes minus the
	// previous tier's), used to label idle rows in multi-tier in-game drops.
	StepMinutes                  map[string]time.Duration
}

type flexibleStrings []string

func (s *flexibleStrings) UnmarshalJSON(data []byte) error {
	if string(data) == "null" {
		*s = nil
		return nil
	}
	var many []string
	if err := json.Unmarshal(data, &many); err == nil {
		*s = many
		return nil
	}
	var one string
	if err := json.Unmarshal(data, &one); err != nil {
		return err
	}
	if strings.TrimSpace(one) == "" {
		*s = nil
	} else {
		*s = []string{one}
	}
	return nil
}

type dropsCatalog struct {
	Games []struct {
		Game      string `json:"game"`
		Source    string `json:"source"`
		Campaigns []struct {
			ID          string          `json:"id"`
			Name        string          `json:"name"`
			StartsAt    *time.Time      `json:"starts_at"`
			EndsAt      *time.Time      `json:"ends_at"`
			AllChannels bool            `json:"all_channels"`
			Channels    flexibleStrings `json:"channels"`
			Drops       []struct {
				Name        string `json:"name"`
				Requirement string `json:"requirement"`
			} `json:"drops"`
		} `json:"campaigns"`
	} `json:"games"`
}

type badgesCatalog struct {
	Sets []struct {
		Versions []struct {
			Title       string `json:"title"`
			Description string `json:"description"`
			ImageURL4x  string `json:"image_url_4x"`
			ImageURL2x  string `json:"image_url_2x"`
			ImageURL1x  string `json:"image_url_1x"`
		} `json:"versions"`
	} `json:"sets"`
}

type badgeDefinition struct {
	Title       string
	Description string
	ImageURL    string
}

var badgeWordsRE = regexp.MustCompile(`[a-z0-9]+`)

var romanBadgeNumbers = map[string]string{
	"i": "1", "ii": "2", "iii": "3", "iv": "4", "v": "5",
	"vi": "6", "vii": "7", "viii": "8", "ix": "9", "x": "10",
}

func words(s string) []string { return badgeWordsRE.FindAllString(strings.ToLower(s), -1) }

func normalizedBadgeWords(s string) []string {
	result := words(s)
	for i, word := range result {
		if number, ok := romanBadgeNumbers[word]; ok {
			result[i] = number
		}
	}
	return result
}
func comparableWords(s string) []string {
	w := normalizedBadgeWords(s)
	if len(w) >= 2 && w[len(w)-2] == "chat" && w[len(w)-1] == "badge" {
		w = w[:len(w)-2]
	} else if len(w) > 0 && w[len(w)-1] == "badge" {
		w = w[:len(w)-1]
	}
	return w
}
func equalWords(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i] != b[i] {
			return false
		}
	}
	return true
}

func isBadgeReward(reward, game, badge string) bool {
	rw := comparableWords(reward)
	bw := comparableWords(badge)
	if len(rw) == 0 || len(bw) == 0 {
		return false
	}
	if equalWords(rw, bw) {
		return true
	}
	gw := make(map[string]bool)
	for _, w := range normalizedBadgeWords(game) {
		gw[w] = true
	}
	if len(bw) > len(rw) && equalWords(bw[len(bw)-len(rw):], rw) {
		for _, p := range bw[:len(bw)-len(rw)] {
			if gw[p] {
				return true
			}
		}
	}
	if len(rw) > len(bw) && equalWords(rw[len(rw)-len(bw):], bw) {
		for _, p := range rw[:len(rw)-len(bw)] {
			if gw[p] {
				return true
			}
		}
	}
	return false
}

var slugApostropheReplacer = strings.NewReplacer("'", "", "\u2019", "")

func slugify(s string) string { return strings.Join(words(slugApostropheReplacer.Replace(s)), "-") }

func canonicalGameSlug(source, game string) string {
	// twitchdrops.app currently exposes canonical game pages as /game/<slug>.
	// If that contract changes, fall back to the normalized display name.
	parsed, err := url.Parse(source)
	if err == nil {
		parts := strings.Split(strings.Trim(parsed.Path, "/"), "/")
		for i := 0; i+1 < len(parts); i++ {
			if parts[i] != "game" {
				continue
			}
			slug := strings.ToLower(strings.TrimSpace(parts[i+1]))
			if slug != "" && slugify(slug) == slug {
				return slug
			}
		}
	}
	return slugify(game)
}

// Keep payment detection narrow and Twitch-specific. Word boundaries avoid
// prefix false positives, while roots cover regular inflections without an
// open-ended dictionary of everyday words.
var paidBadgeWordRE = regexp.MustCompile(`^(?:subs?|subscrib(?:e[ds]?|ing|ers?)|subscriptions?|gift(?:s|ed|ing)?|bits|donat(?:e[ds]?|ing|ions?)|purchas(?:e[ds]?|ing))$`)

// Everyday payment-adjacent words are only considered paid when they appear
// in an unambiguous entitlement phrase. This keeps "watch a bit" and "pay
// attention" eligible while rejecting descriptions such as "buying a tier".
var paidBadgePhraseRE = regexp.MustCompile(`(?:\b(?:buy|buys|buying|bought)\b(?:\s+[a-z0-9]+){0,3}\s+\b(?:tiers?|game|edition|bundle|subs?|subscriptions?)\b|\bprime\s+(?:gaming|subs?|subscriptions?|rewards?)\b|\bcheer(?:s|ed|ing)?\s+(?:[0-9]+|to\s+unlock|with\s+bits)\b|\b(?:pay|pays|paying|paid)\s+to\s+unlock\b|\b(?:paid|payments?)\s+(?:badges?|rewards?|tiers?|subs?|subscriptions?)\b)`)

var nonWatchCatalogRE = regexp.MustCompile(`(?i)\b(?:evolv(?:e[ds]?|ing)|evolutions?|subbing|clip(?:s|ped|ping)?|chat(?:s|ted|ting)?|securing\s+all)\b`)

func badgeRequiresPayment(description string) bool {
	if nonWatchCatalogRE.MatchString(description) {
		return true
	}
	descriptionWords := words(description)
	for _, word := range descriptionWords {
		if paidBadgeWordRE.MatchString(word) {
			return true
		}
	}
	return paidBadgePhraseRE.MatchString(strings.Join(descriptionWords, " "))
}

func badgeTitlesForWatchReward(reward, game, campaign string, badges []badgeDefinition) ([]string, bool) {
	if nonWatchCatalogRE.MatchString(campaign) {
		return nil, false
	}
	for _, badge := range badges {
		if !badgeRequiresPayment(badge.Description) && isBadgeReward(reward, game, badge.Title) {
			return []string{badge.Title}, false
		}
	}

	campaignKey := strings.Join(words(campaign), " ")
	if len(words(campaign)) < 2 {
		return nil, false
	}
	var matches []string
	for _, badge := range badges {
		if badgeRequiresPayment(badge.Description) {
			continue
		}
		description := strings.Join(words(badge.Description), " ")
		if strings.Contains(description, campaignKey) {
			matches = append(matches, badge.Title)
		}
	}
	if len(matches) > 1 {
		return matches, true
	}
	return matches, false
}

func appendUnique(values []string, additions ...string) []string {
	for _, addition := range additions {
		found := false
		for _, value := range values {
			if strings.EqualFold(value, addition) {
				found = true
				break
			}
		}
		if !found {
			values = append(values, addition)
		}
	}
	return values
}

func fetchJSON(ctx context.Context, client *http.Client, url string, dst any) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return err
	}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("catalog returned HTTP %d", resp.StatusCode)
	}
	limited := io.LimitReader(resp.Body, maxCatalogBytes+1)
	data, err := io.ReadAll(limited)
	if err != nil {
		return err
	}
	if len(data) > maxCatalogBytes {
		return fmt.Errorf("catalog exceeds %d bytes", maxCatalogBytes)
	}
	if err := json.Unmarshal(data, dst); err != nil {
		return fmt.Errorf("invalid catalog JSON: %w", err)
	}
	return nil
}

type badgeCatalogSkipLogger func(campaign, reward, reason string, matches []string)

func loadBadgeCampaigns(ctx context.Context, client *http.Client, dropsURL, badgesURL string, now time.Time, logSkip badgeCatalogSkipLogger) ([]badgeCampaign, error) {
	if dropsURL == "" {
		dropsURL = defaultDropsCatalogURL
	}
	if badgesURL == "" {
		badgesURL = defaultBadgesCatalogURL
	}
	var dc dropsCatalog
	if err := fetchJSON(ctx, client, dropsURL, &dc); err != nil {
		return nil, fmt.Errorf("drops catalog: %w", err)
	}
	var bc badgesCatalog
	if err := fetchJSON(ctx, client, badgesURL, &bc); err != nil {
		return nil, fmt.Errorf("badges catalog: %w", err)
	}
	var badges []badgeDefinition
	badgeImages := make(map[string]string)
	for _, set := range bc.Sets {
		for _, v := range set.Versions {
			if strings.TrimSpace(v.Title) != "" {
				img := v.ImageURL4x
				if img == "" {
					img = v.ImageURL2x
				}
				if img == "" {
					img = v.ImageURL1x
				}
				badges = append(badges, badgeDefinition{Title: v.Title, Description: v.Description, ImageURL: img})
				if img != "" {
					badgeImages[strings.ToLower(strings.TrimSpace(v.Title))] = img
				}
			}
		}
	}
	var result []badgeCampaign
	for _, game := range dc.Games {
		gameSlug := canonicalGameSlug(game.Source, game.Game)
		for _, campaign := range game.Campaigns {
			if campaign.StartsAt != nil && campaign.StartsAt.After(now) {
				continue
			}
			if campaign.EndsAt == nil || !campaign.EndsAt.After(now) {
				continue
			}
			if strings.TrimSpace(campaign.ID) == "" {
				if logSkip != nil {
					logSkip(campaign.Name, "", "missing campaign ID", nil)
				}
				continue
			}
			if nonWatchCatalogRE.MatchString(campaign.Name) {
				if logSkip != nil {
					logSkip(campaign.Name, "", "non-watch campaign", nil)
				}
				continue
			}
			var matches []string
			watchTimes := make(map[string]time.Duration)
			watchDrops := 0
			hadAmbiguousDrop := false
			lastUnmatchedDrop := ""
			for _, drop := range campaign.Drops {
				if !strings.HasPrefix(strings.ToLower(strings.TrimSpace(drop.Requirement)), "watch ") {
					continue
				}
				watchDrops++
				rewardMatches, rewardAmbiguous := badgeTitlesForWatchReward(drop.Name, game.Game, campaign.Name, badges)
				if rewardAmbiguous {
					hadAmbiguousDrop = true
					if logSkip != nil {
						logSkip(campaign.Name, drop.Name, "ambiguous badge matches", rewardMatches)
					}
					// Keep clean matches from this campaign; ambiguous drops remain
					// visible in logs but are not treated as owned-badge evidence.
					continue
				}
				if len(rewardMatches) == 0 {
					lastUnmatchedDrop = drop.Name
				}
				matches = appendUnique(matches, rewardMatches...)
				for _, name := range rewardMatches {
					watchTimes[name] = max(watchTimes[name], watchRequirement(drop.Requirement))
				}
			}
			if len(matches) == 0 {
				if watchDrops > 0 && !hadAmbiguousDrop && logSkip != nil {
					logSkip(campaign.Name, lastUnmatchedDrop, "no badge match", nil)
				}
				continue
			}
			sort.Strings(matches)
			badgeImg := ""
			for _, m := range matches {
				if img := badgeImages[strings.ToLower(strings.TrimSpace(m))]; img != "" {
					badgeImg = img
					break
				}
			}
			entry := badgeCampaign{ID: campaign.ID, Name: campaign.Name, GameName: game.Game, GameSlug: gameSlug, BadgeImageURL: badgeImg, EndsAt: *campaign.EndsAt, AllChannels: campaign.AllChannels, HasAmbiguousDrops: hadAmbiguousDrop, Channels: campaign.Channels, BadgeNames: matches}
			entry.WatchTimes = watchTimes
			if campaign.StartsAt != nil {
				entry.StartsAt = *campaign.StartsAt
			}
			duplicate := -1
			for i := range result {
				if result[i].ID == entry.ID {
					duplicate = i
					break
				}
			}
			if duplicate < 0 {
				result = append(result, entry)
			} else {
				result[duplicate] = mergeBadgeCampaigns(result[duplicate], entry)
			}
		}
	}
	return result, nil
}

func normalizedBadgeName(name string) string {
	return strings.Join(comparableWords(name), " ")
}

func sameBadgeNames(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	left := make([]string, len(a))
	right := make([]string, len(b))
	for i := range a {
		left[i] = normalizedBadgeName(a[i])
	}
	for i := range b {
		right[i] = normalizedBadgeName(b[i])
	}
	sort.Strings(left)
	sort.Strings(right)
	return equalWords(left, right)
}

func mergeBadgeCampaigns(a, b badgeCampaign) badgeCampaign {
	merged := a
	if b.EndsAt.Before(a.EndsAt) {
		merged = b
	}
	merged.AllChannels = a.AllChannels || b.AllChannels
	merged.HasAmbiguousDrops = a.HasAmbiguousDrops || b.HasAmbiguousDrops
	merged.Channels = appendUnique(append([]string(nil), a.Channels...), b.Channels...)
	merged.BadgeNames = appendUniqueBadgeNames(append([]string(nil), a.BadgeNames...), b.BadgeNames...)
	merged.WatchTimes = make(map[string]time.Duration)
	for _, times := range []map[string]time.Duration{a.WatchTimes, b.WatchTimes} {
		for name, duration := range times {
			if duration > merged.WatchTimes[name] {
				merged.WatchTimes[name] = duration
			}
		}
	}
	sort.Strings(merged.BadgeNames)
	return merged
}

func appendUniqueBadgeNames(values []string, additions ...string) []string {
	for _, addition := range additions {
		key := normalizedBadgeName(addition)
		found := false
		for _, value := range values {
			if normalizedBadgeName(value) == key {
				found = true
				break
			}
		}
		if !found {
			values = append(values, addition)
		}
	}
	return values
}

func ownsCampaignBadge(c badgeCampaign, owned map[string]struct{}) bool {
	if len(c.BadgeNames) == 0 || c.HasAmbiguousDrops {
		return false
	}
	for _, reward := range c.BadgeNames {
		if !c.ownsBadge(reward, owned) {
			return false
		}
	}
	return true
}

type completedCampaignSignature struct {
	ID, GameSlug, Name string
	EndsAt             time.Time
}

func completedCampaigns(raw json.RawMessage) ([]completedCampaignSignature, error) {
	var inv struct {
		Completed []struct {
			Campaign *struct {
				ID     string    `json:"id"`
				Name   string    `json:"name"`
				EndAt  time.Time `json:"endAt"`
				EndsAt time.Time `json:"endsAt"`
				Game   struct {
					Name        string `json:"name"`
					DisplayName string `json:"displayName"`
				} `json:"game"`
			} `json:"campaign"`
		} `json:"completedRewardCampaigns"`
	}
	if err := json.Unmarshal(raw, &inv); err != nil {
		return nil, fmt.Errorf("parse completed reward campaigns: %w", err)
	}
	var result []completedCampaignSignature
	for _, item := range inv.Completed {
		if item.Campaign == nil {
			continue
		}
		end := item.Campaign.EndAt
		if end.IsZero() {
			end = item.Campaign.EndsAt
		}
		game := item.Campaign.Game.DisplayName
		if game == "" {
			game = item.Campaign.Game.Name
		}
		if game != "" && item.Campaign.Name != "" && !end.IsZero() {
			result = append(result, completedCampaignSignature{item.Campaign.ID, slugify(game), strings.ToLower(strings.TrimSpace(item.Campaign.Name)), end})
		}
	}
	return result, nil
}

func campaignCompleted(c badgeCampaign, completed []completedCampaignSignature) bool {
	for _, s := range completed {
		if c.ID != "" && s.ID != "" && c.ID == s.ID {
			return true
		}
		if c.matchesInventory(s.GameSlug, s.Name, s.EndsAt) {
			return true
		}
	}
	return false
}

func (c badgeCampaign) matchesInventory(gameSlug, name string, end time.Time) bool {
	const tolerance = 5 * time.Second
	delta := c.EndsAt.Sub(end)
	return c.GameSlug == gameSlug && strings.EqualFold(strings.TrimSpace(c.Name), strings.TrimSpace(name)) &&
		!end.IsZero() && delta > -tolerance && delta < tolerance
}

func watchRequirement(requirement string) time.Duration {
	remainder, ok := strings.CutPrefix(strings.ToLower(strings.TrimSpace(requirement)), "watch ")
	if !ok {
		return 0
	}
	duration, err := time.ParseDuration(strings.ReplaceAll(remainder, " ", ""))
	if err != nil || duration < time.Minute || duration%time.Minute != 0 {
		return 0
	}
	return duration
}

type badgeInventoryCampaign struct {
	ID             string    `json:"id"`
	Name           string    `json:"name"`
	Description    string    `json:"description"`
	Status         string    `json:"status"`
	StartAt        time.Time `json:"startAt"`
	EndAt          time.Time `json:"endAt"`
	ImageURL       string    `json:"imageURL"`
	AccountLinkURL string    `json:"accountLinkURL"`
	Game           struct {
		ID          string `json:"id"`
		Slug        string `json:"slug"`
		Name        string `json:"name"`
		DisplayName string `json:"displayName"`
		BoxArtURL   string `json:"boxArtURL"`
	} `json:"game"`
	Self *struct {
		IsAccountConnected bool `json:"isAccountConnected"`
	} `json:"self"`
	Allow *struct {
		IsEnabled bool `json:"isEnabled"`
		Channels  []struct {
			Name  string `json:"name"`
			Login string `json:"login"`
		} `json:"channels"`
	} `json:"allow"`
	Drops []badgeInventoryDrop `json:"timeBasedDrops"`
}

type badgeInventoryDrop struct {
	Name            string            `json:"name"`
	StartAt         time.Time         `json:"startAt"`
	EndAt           time.Time         `json:"endAt"`
	RequiredMinutes int               `json:"requiredMinutesWatched"`
	RequiredSubs    int               `json:"requiredSubs"`
	Preconditions   []json.RawMessage `json:"preconditionDrops"`
	Benefits        []struct {
		Benefit struct {
			Name          string `json:"name"`
			ImageAssetURL string `json:"imageAssetURL"`
		} `json:"benefit"`
	} `json:"benefitEdges"`
	Self *struct {
		Minutes  int    `json:"currentMinutesWatched"`
		Claimed  bool   `json:"isClaimed"`
		Instance string `json:"dropInstanceID"`
		Eligible bool   `json:"hasPreconditionsMet"`
	} `json:"self"`
}

// parseDashboardDropCampaigns parses raw campaign JSON items from
// ViewerDropsDashboard into badgeInventoryCampaign entries and reports how many
// are active vs connected (isAccountConnected == true).
func parseDashboardDropCampaigns(rawItems []json.RawMessage) (campaigns []badgeInventoryCampaign, activeCount, connectedCount int) {
	activeCount = len(rawItems)
	for _, raw := range rawItems {
		var camp badgeInventoryCampaign
		if err := json.Unmarshal(raw, &camp); err != nil || camp.ID == "" {
			continue
		}
		if camp.Self != nil && camp.Self.IsAccountConnected {
			connectedCount++
		}
		campaigns = append(campaigns, camp)
	}
	return campaigns, activeCount, connectedCount
}

// mergeInventoryAndDashboardCampaigns combines dropCampaignsInProgress (which
// has live watched-minute progress) with ViewerDropsDashboard active campaigns
// (which discovers new connected campaigns not yet started).
func mergeInventoryAndDashboardCampaigns(inventory, dashboard []badgeInventoryCampaign) []badgeInventoryCampaign {
	byID := make(map[string]badgeInventoryCampaign, len(inventory)+len(dashboard))
	order := make([]string, 0, len(inventory)+len(dashboard))
	for _, c := range inventory {
		if c.ID == "" {
			continue
		}
		byID[c.ID] = c
		order = append(order, c.ID)
	}
	for _, c := range dashboard {
		if c.ID == "" {
			continue
		}
		if existing, ok := byID[c.ID]; ok {
			if existing.Self == nil && c.Self != nil {
				existing.Self = c.Self
			}
			if existing.ImageURL == "" && c.ImageURL != "" {
				existing.ImageURL = c.ImageURL
			}
			if existing.Status == "" && c.Status != "" {
				existing.Status = c.Status
			}
			if existing.Allow == nil && c.Allow != nil {
				existing.Allow = c.Allow
			}
			if existing.Game.ID == "" && c.Game.ID != "" {
				existing.Game.ID = c.Game.ID
			}
			if existing.Game.Slug == "" && c.Game.Slug != "" {
				existing.Game.Slug = c.Game.Slug
			}
			if len(existing.Drops) == 0 && len(c.Drops) > 0 {
				existing.Drops = c.Drops
			}
			byID[c.ID] = existing
			continue
		}
		byID[c.ID] = c
		order = append(order, c.ID)
	}
	merged := make([]badgeInventoryCampaign, 0, len(order))
	for _, id := range order {
		merged = append(merged, byID[id])
	}
	return merged
}

const defaultDropsCampaignsURL = "https://www.twitch.tv/drops/campaigns"

// paidDropCampaignRE rejects sub-only, gift, bits, paid, or evolving drop
// campaigns (including known sub-only badge campaigns) so only strictly free
// watch-to-earn drops appear.
var paidDropCampaignRE = regexp.MustCompile(
	`(?i)(?:\b(?:subs?|subscrib(?:e[ds]?|ing|ers?)|subbing|subscriptions?|gift(?:s|ed|ing)?|bits|cheer(?:s|ed|ing)?|paid|purchas(?:e[ds]?|ing)|evolv(?:e[ds]?|ing)|evolutions?)\b|warrior\s+jar\s+alexander|horde\s+and\s+alliance\s+badges?|doom:\s*the\s+dark\s+ages\s+badge|gallica\s+badge)`,
)

func isPaidOrSubDropCampaign(camp badgeInventoryCampaign) bool {
	if paidDropCampaignRE.MatchString(camp.Name) || paidDropCampaignRE.MatchString(camp.Description) {
		return true
	}
	if len(camp.Drops) > 0 {
		hasFreeWatchDrop := false
		// Sort drops ascending by RequiredMinutes so we always track the lowest unclaimed tier first.
		sortedDrops := make([]badgeInventoryDrop, len(camp.Drops))
		copy(sortedDrops, camp.Drops)
		sort.SliceStable(sortedDrops, func(i, j int) bool {
			return sortedDrops[i].RequiredMinutes < sortedDrops[j].RequiredMinutes
		})
		for _, d := range sortedDrops {
			if d.RequiredSubs == 0 && d.RequiredMinutes > 0 {
				hasFreeWatchDrop = true
				break
			}
		}
		if !hasFreeWatchDrop {
			return true
		}
	}
	return false
}

// allActiveInGameDropCampaigns extracts all active, unclaimed watch-time
// in-game drop campaigns (both linked and unlinked) from the user's Twitch
// inventory/dashboard. Linked campaigns have IsLinked=true and are eligible
// for Auto-mining; unlinked campaigns have IsLinked=false and carry
// AccountLinkURL so the UI can prompt the user to link their account.
func allActiveInGameDropCampaigns(inventory []badgeInventoryCampaign, now time.Time) []badgeCampaign {
	var out []badgeCampaign
	for _, camp := range inventory {
		if camp.ID == "" || isPaidOrSubDropCampaign(camp) {
			continue
		}
		if camp.Status != "" && !strings.EqualFold(camp.Status, "ACTIVE") {
			continue
		}
		if !camp.StartAt.IsZero() && camp.StartAt.After(now) {
			continue
		}
		if camp.EndAt.IsZero() || !camp.EndAt.After(now) {
			continue
		}

		linked := camp.Self != nil && camp.Self.IsAccountConnected
		linkURL := strings.TrimSpace(camp.AccountLinkURL)
		if linkURL == "" {
			linkURL = defaultDropsCampaignsURL
		}

		var (
			dropNames     []string
			watchTimes    = make(map[string]time.Duration)
			stepTimes     = make(map[string]time.Duration)
			tierImages    = make(map[string]string)
			imageURL      string
		)
		// Per-tier step length = this tier's required minutes minus the previous
		// (lower) tier's, computed over all free watch tiers including claimed ones.
		var tierReqs []int
		for _, d := range camp.Drops {
			if d.RequiredMinutes > 0 && d.RequiredSubs == 0 {
				tierReqs = append(tierReqs, d.RequiredMinutes)
			}
		}
		sort.Ints(tierReqs)
		stepOf := make(map[int]int, len(tierReqs))
		prevReq := 0
		for _, r := range tierReqs {
			if r == prevReq {
				continue
			}
			stepOf[r] = r - prevReq
			prevReq = r
		}
		for _, drop := range camp.Drops {
			if drop.RequiredMinutes <= 0 || drop.RequiredSubs > 0 {
				continue
			}
			if !drop.StartAt.IsZero() && now.Before(drop.StartAt) {
				continue
			}
			if !drop.EndAt.IsZero() && !drop.EndAt.After(now) {
				continue
			}
			remaining := drop.RequiredMinutes
			if drop.Self != nil {
				if drop.Self.Claimed || drop.Self.Instance != "" || drop.Self.Minutes >= remaining {
					continue
				}
				if drop.Self.Minutes > 0 {
					remaining -= drop.Self.Minutes
				}
			}
			if remaining <= 0 {
				continue
			}

			name := strings.TrimSpace(drop.Name)
			dropImg := ""
			if len(drop.Benefits) > 0 {
				if bName := strings.TrimSpace(drop.Benefits[0].Benefit.Name); bName != "" {
					name = bName
				}
				dropImg = drop.Benefits[0].Benefit.ImageAssetURL
				if imageURL == "" && dropImg != "" {
					imageURL = dropImg
				}
			}
			if name == "" {
				continue
			}
			// If multiple tiers share the same benefit name (e.g. "CFB Twitch Pack"
			// at 60m, 120m, 180m, 240m), disambiguate so every unclaimed tier appears
			// as its own entry in the Eligible list.
			if _, exists := watchTimes[name]; exists {
				name = fmt.Sprintf("%s (%dm)", name, drop.RequiredMinutes)
			}
			dropNames = append(dropNames, name)
			watchTimes[name] = time.Duration(remaining) * time.Minute
			if step := stepOf[drop.RequiredMinutes]; step > 0 {
				stepTimes[name] = time.Duration(step) * time.Minute
			}
			if dropImg != "" {
				tierImages[name] = dropImg
			}
		}
		// Keep lowest remaining duration (active/next unclaimed tier) first.
		sort.SliceStable(dropNames, func(i, j int) bool {
			return watchTimes[dropNames[i]] < watchTimes[dropNames[j]]
		})
		// ViewerDropsDashboard omits timeBasedDrops until DropCampaignDetails is
		// fetched; still surface active campaigns so they appear in the queue.
		if len(dropNames) == 0 && len(camp.Drops) == 0 && strings.TrimSpace(camp.Name) != "" {
			dropNames = []string{strings.TrimSpace(camp.Name)}
		}
		if len(dropNames) == 0 {
			continue
		}
		if imageURL == "" {
			imageURL = camp.ImageURL
		}
		if imageURL == "" && camp.Game.BoxArtURL != "" {
			imageURL = strings.ReplaceAll(camp.Game.BoxArtURL, "{width}x{height}", "144x192")
		}

		gameName := camp.Game.DisplayName
		if gameName == "" {
			gameName = camp.Game.Name
		}
		gameSlug := camp.Game.Slug
		if gameSlug == "" && camp.Game.ID != "" {
			gameSlug = model.LookupGameSlug(camp.Game.ID)
		}
		if gameSlug == "" {
			gameSlug = slugify(gameName)
		}

		var channels []string
		if camp.Allow != nil && camp.Allow.IsEnabled {
			for _, ch := range camp.Allow.Channels {
				login := strings.TrimSpace(ch.Login)
				if login == "" {
					login = strings.TrimSpace(ch.Name)
				}
				if login != "" {
					channels = appendUnique(channels, login)
				}
			}
		}

		out = append(out, badgeCampaign{
			ID:             camp.ID,
			Name:           camp.Name,
			GameName:       gameName,
			GameSlug:       gameSlug,
			BadgeImageURL:  imageURL,
			BadgeImageURLs: tierImages,
			AccountLinkURL: linkURL,
			StartsAt:       camp.StartAt,
			EndsAt:         camp.EndAt,
			AllChannels:    len(channels) == 0,
			IsInGameDrop:   true,
			IsLinked:       linked,
			Channels:       channels,
			BadgeNames:     dropNames,
			WatchTimes:     watchTimes,
			StepMinutes:    stepTimes,
		})
	}
	return out
}

// campaignDropProgress extracts live watched/required minute progress for c
// from the user's Twitch inventory so /api/streamers and Drop progress logs
// reflect exact percentages for both badges and connected in-game drops.
func campaignDropProgress(c badgeCampaign, inventory []badgeInventoryCampaign) *model.BadgeDropProgress {
	for _, camp := range inventory {
		gameSlug := camp.Game.Slug
		if gameSlug == "" {
			gameSlug = slugify(camp.Game.Name)
		}
		if camp.ID != c.ID && !c.matchesInventory(gameSlug, camp.Name, camp.EndAt) {
			continue
		}
		gameName := camp.Game.DisplayName
		if gameName == "" {
			gameName = camp.Game.Name
		}
		if gameName == "" {
			gameName = c.GameName
		}
		// Sort drops ascending by RequiredMinutes so we always track the lowest unclaimed tier first.
		sortedDrops := make([]badgeInventoryDrop, len(camp.Drops))
		copy(sortedDrops, camp.Drops)
		sort.SliceStable(sortedDrops, func(i, j int) bool {
			return sortedDrops[i].RequiredMinutes < sortedDrops[j].RequiredMinutes
		})
		for _, d := range sortedDrops {
			if d.RequiredMinutes <= 0 || d.RequiredSubs > 0 {
				continue
			}
			watched := 0
			claimed := false
			claimable := false
			instanceID := ""
			if d.Self != nil {
				if d.Self.Claimed {
					continue
				}
				watched = d.Self.Minutes
				if watched < 0 {
					watched = 0
				}
				instanceID = d.Self.Instance
				claimable = instanceID != ""
			}
			pct := 0
			if d.RequiredMinutes > 0 {
				pct = (watched * 100) / d.RequiredMinutes
				if pct > 100 {
					pct = 100
				}
			}
			reward := strings.TrimSpace(d.Name)
			if len(d.Benefits) > 0 && strings.TrimSpace(d.Benefits[0].Benefit.Name) != "" {
				reward = strings.TrimSpace(d.Benefits[0].Benefit.Name)
			}
			if reward == "" {
				reward = c.Name
			}
			return &model.BadgeDropProgress{
				Reward:          reward,
				Game:            gameName,
				DropInstanceID:  instanceID,
				WatchedMinutes:  watched,
				RequiredMinutes: d.RequiredMinutes,
				ProgressPercent: pct,
				IsClaimable:     claimable,
				IsClaimed:       claimed,
			}
		}
	}
	return nil
}

// connectedInGameDropCampaigns extracts active, unclaimed watch-time in-game
// drop campaigns from the user's Twitch inventory/dashboard, strictly requiring
// isAccountConnected == true so unlinked games are never auto-farmed.
func connectedInGameDropCampaigns(inventory []badgeInventoryCampaign, now time.Time) []badgeCampaign {
	var out []badgeCampaign
	for _, c := range allActiveInGameDropCampaigns(inventory, now) {
		if c.IsLinked {
			out = append(out, c)
		}
	}
	return out
}

func (c badgeCampaign) nextReward(owned map[string]struct{}, inventory []badgeInventoryCampaign, now time.Time) model.RewardDeadline {
	var next model.RewardDeadline
	for _, name := range c.BadgeNames {
		if c.ownsBadge(name, owned) {
			continue
		}
		reward := c.badgeDeadline(name, inventory, now)
		start := reward.LatestStart()
		if reward.Remaining > 0 && start.Sub(now) >= model.RewardDeadlineSafetyMargin &&
			(next.Remaining == 0 || start.Before(next.LatestStart())) {
			next = reward
		}
	}
	return next
}

func (c badgeCampaign) ownsBadge(name string, owned map[string]struct{}) bool {
	for title := range owned {
		if isBadgeReward(name, c.GameName, title) {
			return true
		}
	}
	return false
}

func (c badgeCampaign) badgeDeadline(name string, inventory []badgeInventoryCampaign, now time.Time) model.RewardDeadline {
	for _, campaign := range inventory {
		game := campaign.Game.Slug
		if game == "" {
			game = slugify(campaign.Game.Name)
		}
		if campaign.ID != c.ID && !c.matchesInventory(game, campaign.Name, campaign.EndAt) {
			continue
		}
		for _, drop := range campaign.Drops {
			for _, benefit := range drop.Benefits {
				if isBadgeReward(benefit.Benefit.Name, c.GameName, name) {
					return drop.deadline(c.EndsAt, now)
				}
			}
		}
	}
	return model.RewardDeadline{EndAt: c.EndsAt, Remaining: c.WatchTimes[name]}
}

func (d badgeInventoryDrop) deadline(end, now time.Time) model.RewardDeadline {
	if d.RequiredSubs > 0 || now.Before(d.StartAt) || d.RequiredMinutes <= 0 ||
		(d.Self == nil && len(d.Preconditions) > 0) {
		return model.RewardDeadline{}
	}
	if !d.EndAt.IsZero() && d.EndAt.Before(end) {
		end = d.EndAt
	}
	remaining := d.RequiredMinutes
	if d.Self != nil {
		if d.Self.Claimed || d.Self.Instance != "" || !d.Self.Eligible || d.Self.Minutes < 0 || d.Self.Minutes >= remaining {
			return model.RewardDeadline{}
		}
		remaining -= d.Self.Minutes
	}
	if remaining > int(end.Sub(now)/time.Minute) {
		return model.RewardDeadline{}
	}
	return model.RewardDeadline{EndAt: end, Remaining: time.Duration(remaining) * time.Minute}
}
