# Cursed Marriage

A client-only Fabric mod for consensual Minecraft marriage, adoption, and
family bookkeeping. It can run entirely locally, or use the included
Cloudflare Worker and D1 database so relationships stay synchronized while
players are offline.

[Modrinth](https://modrinth.com/mod/cursed-marriage). (Unlisted because it is AI made rule 6.2b)
[Download releases](https://github.com/JohnsonArnek/Cursed-Marriage/releases) ·
[Report an issue](https://github.com/JohnsonArnek/Cursed-Marriage/issues) ·
[Source code](https://github.com/JohnsonArnek/Cursed-Marriage)

No Minecraft server mod or plugin is required. The result is role-play data
only: it grants no permissions, claims, inheritance, teleportation, or other
server-side powers.

## Target

- Minecraft 26.2
- Fabric Loader 0.19.3
- Fabric API 0.156.0+26.2
- Java 25

## Quick setup

1. Install Fabric Loader, Fabric API, and the latest Cursed Marriage JAR on
   every participating Minecraft account.
2. Start Minecraft and join a world or multiplayer server.
3. On every account, enable the shared cloud family service once:

```text
/familyserver https://cursed-marriage-api.cursed-marriage-backend.workers.dev/
```

4. Wait for the green **Cloud sync connected** message, then use `/marry`,
   `/adopt`, or `/family` normally.

The trailing slash is optional. Every account must use the same backend URL so
offline proposals and family-tree changes synchronize correctly.

## Commands

| Command | Effect |
| --- | --- |
| `/family` | Open your family screen, including inferred extended relatives. |
| `/family <player>` | Open a stored or online player's family screen. |
| `/marry <online-player>` | Send a marriage proposal. |
| `/adopt <online-player>` | Propose becoming that player's parent. |
| `/divorce <player>` | Unilaterally end a recorded marriage. |
| `/disown <player>` | Unilaterally end a recorded adoption relationship. |
| `/familyaccept [player-or-code]` | Accept the only incoming proposal, or select one by player/code. |
| `/familydeny [player-or-code]` | Decline the only incoming proposal, or select one by player/code. |
| `/familypending` | Open the pending-proposal screen with Accept and Decline buttons. |
| `/familyhelp` | Show an in-game command guide. |
| `/familylabel <player> <label\|clear>` | Set or clear your personal label for a relative. |
| `/familyprofile` | Open your relationship-terms profile. |
| `/familyprofile terms <unspecified\|neutral\|masculine\|feminine\|custom>` | Choose how family roles describe you. |
| `/familyprofile custom <role> <term\|clear>` | Set one of your custom family-role terms. |
| `/familyprivacy` | Show cloud visibility and blocked-player counts. |
| `/familyprivacy direct` | Limit your node to direct relatives in extended graph traversal. |
| `/familyprivacy extended` | Allow normal extended-family graph traversal. |
| `/familyblock <player>` | Block proposals and extended traversal between two players. |
| `/familyunblock <player>` | Remove your block for a player. |
| `/familydata export` | Export your local or cloud family data to JSON. |
| `/familydata reset [confirm]` | Preview or confirm a family-data reset. |
| `/familyversion` | Show client/cloud versions and known outdated relatives. |
| `/familyserver` | Show cloud-sync status. |
| `/familyserver <https-url>` | Enable a Cloudflare backend and authenticate. |
| `/familyserver off` | Return to local `/msg` relay mode. |

Marriage edges are symmetric. Adoption edges are directed from parent to child.
The MVP deliberately permits multiple spouses and multiple parents; policy can
be added later without changing the stored graph shape.

The family screen infers siblings, grandparents, grandchildren, aunts/uncles,
nieces/nephews, and cousins from those directed parent-child edges. Its Back and
My Family buttons navigate within one screen, while Close or Escape exits in one
step. Tree View groups roles by generation, List View provides the compact list,
and Pending opens button-based proposal handling.

Each player can optionally choose their own relationship terms. Masculine and
feminine presets produce labels such as husband/wife, father/mother,
grandfather/grandmother, and uncle/aunt. Neutral and unspecified profiles use
gender-neutral wording. Custom profiles can edit every role in the Profile GUI,
and the preference syncs through the cloud so relatives see the chosen terms.
Personal `/familylabel` values stay client-local and take priority over the
synced profile wording.

Adoption proposals that would create an ancestry cycle require the command to
be repeated within 30 seconds. This warns about accidental loops without
forbidding deliberately cursed family graphs.

Cloud privacy can limit extended traversal and block proposals from selected
players. Data reset requires the explicit `confirm` word; export is always
available first. Personal relationship labels remain client-local.

Divorce and disowning do not require consent from the other participant. In
cloud mode the shared relationship is ended immediately, even when the other
player is offline. In local mode, the mod relays the removal when the other
player is online.

## Build and test

```powershell
./gradlew.bat build
```

The distributable JAR is written to `build/libs/cursed-marriage-0.6.0.jar`.
Install it in each participating client's `mods` folder alongside Fabric API.

For a multiplayer test, launch two accounts, join a server that supports
`/msg <player> <message>`, then propose from one client and accept on the other.
The protocol messages are suppressed when Fabric receives them through a known
chat/system-message path.

## Cloudflare setup

The backend lives in `backend/` and requires Node.js 22 or newer. It uses a
Cloudflare Worker for the HTTP API and D1 for persistent storage.

This workspace is already deployed at:

```text
https://cursed-marriage-api.cursed-marriage-backend.workers.dev
```

Enable it in Minecraft on every participating client:

```text
/familyserver https://cursed-marriage-api.cursed-marriage-backend.workers.dev
```

The checked-in Wrangler configuration is bound to the deployed
`cursed-marriage` D1 database. To test and redeploy changes from this machine:

```powershell
cd backend
npm install
npm run check
npm run deploy
```

For a fresh Cloudflare account, create a replacement database first:

```powershell
cd backend
npm install
npm run check
npx wrangler login --use-keyring
npx wrangler d1 create cursed-marriage --location eeur
```

Copy the returned database UUID into `backend/wrangler.jsonc` as
`database_id`, replacing the all-zero placeholder. Then migrate and deploy:

```powershell
npm run deploy
```

Wrangler prints a URL such as
`https://cursed-marriage-api.<account>.workers.dev`. Every participating player
must select that same service with `/familyserver`.

The mod authenticates by signing a one-time challenge with Minecraft's
Mojang-certified profile key. The Worker verifies that proof together with the
account's Mojang-signed profile property, so the Minecraft access token is never
sent to the Worker and the Worker does not need to call Mojang. The Worker stores
only a SHA-256 hash of its own 30-day session token.

Cloud proposals can target an offline player after that player has connected to
the same backend at least once. State refreshes every 15 seconds. The local JSON
file remains an offline cache, and pre-cloud relationships remain as legacy
local records until they are recreated through the shared service.

For local backend development, `http://localhost` and `http://127.0.0.1` URLs
are accepted; remote backends must use HTTPS.

## Data and trust model

Each account stores data in:

```text
config/cursed-marriage/<minecraft-uuid>.json
```

Writes use a temporary file plus an atomic replacement where the filesystem
supports it. If a file cannot be parsed, the mod copies it to a timestamped
`.broken-*` backup before starting with an empty graph.

Cloud-managed records are authoritative for their player pair and are retained
in D1, including an append-only relationship event record. Either participant
may end a relationship. Local-mode data is editable by the player and should be
treated only as consensual RP metadata.

The per-player backend settings file beside the family JSON contains the
Worker-issued bearer token. Treat that file like a login session and do not
share it. Some servers rename, disable, filter, or rewrite `/msg`; those servers
may break local relay mode but do not affect cloud mode.

## Protocol

The compact, versioned relay is short enough for Minecraft chat:

```text
[CMF1]|<P/C/R/D/O>|<M/A>|<id>|<initiator-uuid>|<initiator-name>|<target-uuid>|<target-name>|<unix-ms>
```

- `P`, `C`, `R`, `D`, and `O`: propose, confirm, reject, divorce, disown
- `M` and `A`: marriage and adoption

Unknown versions and malformed payloads are ignored.

## Development transparency

A substantial portion of this project's code and documentation was generated
with OpenAI Codex under the maintainer's direction, testing, and acceptance.
The source is published in full so users and contributors can inspect, build,
and audit every release. The mod does not use generative AI at runtime and does
not include AI-generated visual or audio assets.
