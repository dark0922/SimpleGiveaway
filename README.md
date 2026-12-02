# Simple Giveaway

A simple manual giveaway for Paper 26.2 (works on newer versions too). Players enter, staff close entries, a wheel of player heads
spins in mid-air and picks the winner. The plugin never touches items: the host hands the prize over.

## Build
Needs JDK 25 and Gradle.

    gradle build

The jar is `build/libs/SimpleGiveaway-1.0.0.jar`. No Gradle? Push this folder to a GitHub repo and
the included workflow (`.github/workflows/build.yml`) builds the jar for free: open the Actions tab,
open the latest run and download the `SimpleGiveaway` artifact.

## Install
1. Put the jar in the backend Paper server's `plugins` folder (not the Velocity proxy).
2. Floodgate is optional. If it is installed, Bedrock players show as a Steve head.
3. Start the server, then edit `plugins/SimpleGiveaway/config.yml` if you like.
4. Give staff permissions (below).

## Commands
| Command | Alias | Who |
|---|---|---|
| /giveaway start [prize text] | /gstart | host |
| /giveaway enter | /genter | everyone |
| /giveaway withdraw | /gwithdraw | everyone |
| /giveaway status | /gstatus | everyone (names for host/manager) |
| /giveaway close | /gclose | host, manager |
| /giveaway cancel | /gcancel | host, manager |
| /giveaway remove <player> | /gremove | host, manager |
| /giveaway reload | | admin |
| /giveaway test [count] | | admin |

## Permissions
- giveaway.enter (default: everyone)
- giveaway.host (default: op) start a giveaway and control your own
- giveaway.manage (default: op) control any giveaway, as the backup for the host
- giveaway.admin (default: op) reload and test

## Testing on your own
Run `/giveaway test 10`. It spins the wheel with 10 fake entrants, only you see it, and nothing
is saved. If the heads sit too high or low on the ring, change `wheel.head-offset` in config.yml
and run `/giveaway reload`.

## Notes
- Winner is picked at random from everyone who entered when entries lock. No online/AFK rules.
- If the winner is offline the host and managers get a private note and decide what to do.
- Titles, chat and sounds go to participants and the host; fireworks are visible to everyone.
- Entries live in memory only. A restart ends any giveaway in progress.
- Results are appended to `plugins/SimpleGiveaway/giveaways.log`.
