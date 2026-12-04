<div align="center">

# 🎡 Simple Giveaway

**A manual giveaway plugin for Paper with a spinning wheel of player heads.**

![Paper](https://img.shields.io/badge/Paper-26.2-blue) ![Java](https://img.shields.io/badge/Java-25-orange) ![Bedrock](https://img.shields.io/badge/Bedrock-supported-green)

</div>

---

A host starts a giveaway, players enter, and a wheel of **player heads** spins in mid-air to pick a
random winner, with effects, sounds and fireworks.

> **The plugin never touches items.** The host decides the prize and hands it over by hand.

## Features

- 🎡 **Spinning head wheel.** Every entrant's head appears on a wheel. Bedrock players (Geyser/Floodgate) show as a Steve head.
- 🎆 **Effects.** A floating block with particle beams, a fireworks show and winner sounds.
- 📟 **Action-bar HUD.** Shows the giveaway status to everyone who joined, from entries to the winner.
- ⚖️ **Fair and simple.** The winner is picked at random from everyone who entered. The host can't enter their own giveaway.

## How it works

1. The host starts a giveaway with **`/gstart`** (a prize name is optional).
2. Players join with **`/genter`**.
3. The host closes the queue with **`/gclose`**, or it **closes by itself** after a short time. At least 2 players are needed.
4. A short countdown gives players a last chance to join, then entries **lock**.
5. The wheel spins and the winner is announced.
6. The host hands the winner the prize.

## Commands

Everything starts with `/giveaway <argument>`. The short alias in brackets does the same thing.

| Command | Description | Permission |
|---|---|---|
| `/giveaway` | Shows the active giveaway and the help menu | `giveaway.enter` |
| `/giveaway enter` (`/genter`) | Join the giveaway | `giveaway.enter` |
| `/giveaway withdraw` (`/gwithdraw`) | Leave the giveaway (until entries lock) | `giveaway.enter` |
| `/giveaway status` (`/gstatus`) | Check the giveaway status | `giveaway.enter` |
| `/giveaway start [prize]` (`/gstart`) | Start a giveaway. The prize is optional | `giveaway.host` |
| `/giveaway close` (`/gclose`) | Close the queue and spin the wheel | `giveaway.host` / `giveaway.manage` |
| `/giveaway cancel` (`/gcancel`) | Cancel before the wheel spins | `giveaway.host` / `giveaway.manage` |
| `/giveaway remove <player>` (`/gremove`) | Remove a player from the giveaway | `giveaway.host` / `giveaway.manage` |

## Permissions

Hosts and managers default to `op`, so **the plugin works immediately with zero configuration**, and everyone
can join a giveaway. No permissions plugin is required.

To let specific ranks (for example a "Staff" group) host giveaways without opping them, grant these nodes in
[LuckPerms](https://luckperms.net/) or any other permissions plugin:

| Node | Description | Default |
|---|---|---|
| `giveaway.enter` | Join, leave and check a giveaway | everyone |
| `giveaway.host` | Start a giveaway and close, cancel or remove players from your own | `op` |
| `giveaway.manage` | Close, cancel or remove players from any giveaway (backup for the host) | `op` |
| `giveaway.*` | Wildcard covering all giveaway nodes | `op` |

**Example (LuckPerms):**

```
/lp group staff permission set giveaway.host true
```

This lets everyone in the `staff` group start and run their own giveaways, while `giveaway.manage` stays
op-only unless separately granted.

## Install

1. Put the jar in your **backend Paper server's** `plugins` folder.
2. Floodgate and Geyser are optional.
3. Start the server and give your staff the permissions above.

**Requires:** Paper 26.2 and Java 25.

## Build

With JDK 25 and Gradle:

    gradle build

The jar is written to `build/libs/`. You can also push this repo to GitHub: the included workflow builds
the jar. Open the **Actions** tab and download the `SimpleGiveaway` artifact.
