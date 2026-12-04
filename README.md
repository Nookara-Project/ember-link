# Ember Link (Minecraft)

The plugin / mod that connects a Minecraft server to Ember: synced chat, join / death / advancement lines, a live
status card and a console. One outbound WebSocket per root (a Velocity proxy, or a standalone Paper / Spigot /
Fabric server); no open ports. It is a normal Ember plugin: everything
it shows is dynamic UI, described in [ember-server PROTOCOL.md](https://github.com/Nookara-Project/ember-server/blob/main/PROTOCOL.md) section 18. How the proxy and
its backends work together is in [docs/SPEC.md](docs/SPEC.md).

| module | jar | runs on |
|---|---|---|
| `core` | (shaded into the others) | shared logic: config, identity, gateway, commands |
| `paper` | `bonfire-paper-<v>.jar` | Paper / Spigot 1.20.4+ (Java 17) |
| `velocity` | `bonfire-velocity-<v>.jar` | Velocity 3.5 (Java 21) |
| `fabric` | `bonfire-fabric-<v>.jar` | Fabric 26.2 + Fabric API (Java 25) |

## In Ember

Make a channel of the type **Dynamic** and pick the Minecraft server there (or run `ember link XXXX-XXXX` with the code it
shows). Then say what the channel is for:

- **Join info**: the address, who is playing, version, TPS and uptime, live.
- **Synced chat**: chat both ways, with joins, leaves, deaths, advancements, starts and stops as small lines (each can be off).
- **Console**: the server's log and a box to run commands. Only people who can manage the Ember server see it.

The gear in the channel changes it later, and everyone's page follows by itself. One Minecraft server can have as many channels as you like.

## Which Ember server it connects to

Out of the box that's chat.nookara.cc. For your own [ember-server](https://github.com/Nookara-Project/ember-server), run in the Minecraft server's console:

```
ember server https://chat.example.com     # any instance URL (http:// for a LAN test box); stored as server= in config.properties
ember server                              # shows where it connects
ember server nookara                      # back to chat.nookara.cc
```

It reconnects to `wss://chat.example.com/plugin-gateway?v=2`, prints its pairing tag and waits to be picked or linked. Behind
Velocity, run the command on the proxy and on each backend (backends connect on their own for their console; they warn when
they point somewhere else than the proxy).

Ember Link 0.3 needs an Ember server with `features.dynamic_ui`. On one without it, stay on 0.2.1. Ember Link before 0.3 still
connects to newer servers, but only its chat works there.

## For plugin authors

`core/src/main/java/net/ikelene/bonfire/core/Ui.java` is a small builder for the pages, and `Views.java` is how this plugin uses it:

```java
Ui.page(false)
    .add(Ui.heading("Vote", 2))
    .add(Ui.part("radio").set("id", "map").set("label", "Next map").set("options", options))
    .add(Ui.button("vote", "Vote", "check", "primary"))
```

## Building

JDK 25 (the Fabric module targets it) and Gradle 9.5:

```
gradle build          # jars in */build/libs, core tests in core
```

The build needs `repo.papermc.io` (Paper + Velocity APIs), `maven.fabricmc.net`, `meta.fabricmc.net` and Mojang's
`piston-meta.mojang.com` / `piston-data.mojang.com` / `libraries.minecraft.net` (Fabric Loom) besides Maven Central.
`gradle/wrapper/gradle-wrapper.jar` is not checked in; `gradle wrapper` regenerates it if you want `./gradlew`.

`core` builds and tests with Maven Central only. `tools/selfhosted-e2e/drive.js` runs the core against a real
throwaway [ember-server](https://github.com/Nookara-Project/ember-server) and checks connect, listing, linking and chat both ways
(clone ember-server next to this repo, or set `EMBER_SERVER=/path/to/ember-server`).

## License

AGPL-3.0, see [LICENSE](LICENSE).
