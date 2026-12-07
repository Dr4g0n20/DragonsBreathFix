# DragonsBreathFix

A Minecraft 1.12.2 / Java 8 Spigot plugin intended to work around an Eaglercraft 1.12.2 client crash involving `EntityAreaEffectCloud`.

## Approach

The server continues to create and tick normal `AreaEffectCloud` entities. Vanilla lingering-potion and dragon's-breath effects therefore remain server-side.

Instead of ProtocolLib, the plugin installs a small Netty channel handler for each connected player. It filters only outgoing 1.12.2 `PacketPlayOutSpawnEntity` packets whose object type is 3 (Area Effect Cloud). Other entity packets continue normally.

The plugin optionally displays coloured `SPELL_MOB` particles around active server-side clouds. These are ordinary 1.12-era particles, not area-effect-cloud entities.

## Requirements

- Minecraft 1.12.2 on Spigot (or a compatible fork retaining the 1.12.2 CraftBukkit/NMS and Netty internals)
- Java 8
- No ProtocolLib or other packet plugin is required

## Build

Run:

```sh
mvn clean package
```

The output JAR is `target/DragonsBreathFix.jar`. Place it in the server's `plugins` folder.

## Important testing notes

This uses version-specific Spigot internals and must be tested on the actual server fork.

- Confirm the plugin enables without ProtocolLib.
- Test with a normal lingering potion, a lingering water bottle, and dragon's breath.
- Confirm potion effects and dragon's-breath damage still happen server-side.
- Confirm Eaglercraft clients no longer receive AreaEffectCloud spawn packets.
- Confirm other entities still appear normally.
- Confirm the replacement particles render correctly on the target Eaglercraft client.

If the server fork changes its internal class or field names, the filter may fail to install or inspect packets; check the server log for warnings.
