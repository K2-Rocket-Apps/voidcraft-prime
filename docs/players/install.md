# Install Voidcraft Prime

Voidcraft Prime runs in Minecraft: Java Edition 1.20.1. The current test server is on a local
network at **`192.168.0.67:25565`**; you must be connected to that same network (or a network
that can reach it). The closed alpha is for invited testers.

## Install the client

1. Install a launcher such as the [Modrinth App](https://modrinth.com/app), or use your existing
   Minecraft, Prism, or CurseForge launcher. Sign in with a Microsoft account that owns Minecraft: Java Edition. Install
   [Java 17](https://adoptium.net/temurin/releases/?version=17) if the launcher cannot find it. On
   macOS, choose the Apple Silicon or Intel download that matches your Mac.
2. Download the current approved Voidcraft jar from the [official CurseForge project](https://www.curseforge.com/minecraft/mc-mods/voidcraft-prime).
   If no approved file is available, ask the organizer. Also download [Fabric API 0.92.6+1.20.1](https://modrinth.com/mod/fabric-api/version/UapVHwiP)
   and [Valkyrien Skies 2.4.11](https://modrinth.com/mod/valkyrien-skies/version/qJr3y5vI) for
   Fabric. Keep the versions exact.
3. Set up Minecraft **1.20.1** with Fabric Loader **0.17.2** in your launcher, then put all three
   downloaded jars in that installation's `mods` folder:
   - **Modrinth App:** Create a new Fabric instance, open it, and use its folder control to find `mods`.
   - **Prism Launcher:** Create a Fabric instance, select **Edit → Mods**, and open its mods folder.
   - **CurseForge App:** Create a custom Fabric profile and open its profile folder to find `mods`.
   - **Minecraft Launcher:** Install Fabric Loader using the [Fabric installer](https://fabricmc.net/use/installer/),
   then use `%appdata%\.minecraft\mods` on Windows or `~/Library/Application Support/minecraft/mods` on macOS.
   Create the `mods` folder if it does not already exist.
4. In your launcher's settings, allocate **4096 MiB (4 GiB)** of memory if your machine has enough
   free RAM. Launch the Fabric installation.
5. Choose **Multiplayer → Add Server**, enter `192.168.0.67:25565`, save, and join.

## Troubleshooting

- If CurseForge has no approved build, ask the test organizer for the current release; do not
  download a jar from an unofficial mirror.
- If a version mismatch says to update your client, get the current jar from the official CurseForge
  page. If it says the server needs updating, tell the organizer the
  client and server versions shown in the message.
- If Minecraft reports incompatible mods, use a fresh Fabric instance and check its exact
  versions above. Avoid adding other mods until the unmodified instance works.
- Set **Options → Video Settings → Graphics** to **Fancy** or **Fast**. Viewscreens do not work in
  **Fabulous** mode. Shader packs and renderer modifications can have additional limits; test the
  unmodified instance first.
- If the server cannot be reached, verify you are on the test network and that the server is running.
  A private `192.168` address cannot be reached directly from the public internet.
