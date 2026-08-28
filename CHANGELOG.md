# Changelog

All notable user-facing changes are documented here.

## 0.6.0 - 2026-08-28

- Added optional relationship-term profiles: unspecified, neutral, masculine,
  feminine, and custom.
- Added a Profile GUI and paged editor for custom family-role wording.
- Synced relationship-term preferences through the Cloudflare backend.
- Kept personal `/familylabel` overrides above synced profile wording.
- Added Cloudflare D1 migration `0003_relationship_terms.sql`.

## 0.5.0 - 2026-08-28

- Added generation-marked Tree View and compact List View.
- Added button-based proposal acceptance and rejection.
- Added inferred grandparents, grandchildren, aunts/uncles, cousins,
  nieces/nephews, and siblings.
- Added graph privacy, player blocking, data export/reset, custom labels,
  version reporting, help, and adoption-cycle warnings.

## 0.4.0 - 2026-08-28

- Added easier proposal acceptance and pending-proposal navigation.
- Expanded cloud state to include the connected family graph.

## 0.3.2 - 2026-08-28

- Fixed `/family` crashes caused by conflicting blur requests.

## 0.3.0 - 2026-08-28

- Added Mojang-certified profile-key authentication for cloud sync.

## 0.2.0 - 2026-08-28

- Added optional Cloudflare Worker and D1 synchronization.

## 0.1.0 - 2026-08-28

- Initial client-only marriage, adoption, divorce, disowning, and local family
  storage implementation.
