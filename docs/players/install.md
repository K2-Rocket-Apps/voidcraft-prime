# Install Voidcraft Prime

Voidcraft Prime runs in Minecraft: Java Edition 1.20.1. The current test server is on a local
network at **`192.168.0.67:25565`**; you must be connected to that same network (or a network
that can reach it). The closed alpha is for invited testers.

## Install the client

1. Install the [Modrinth App](https://modrinth.com/app) for Windows or macOS and sign in
   with a Microsoft account that owns Minecraft: Java Edition. Install
   [Java 17](https://adoptium.net/temurin/releases/?version=17) if the app cannot find it. On macOS,
   choose the download for your Mac's processor.
2. Sign in to the [official Voidcraft download page](https://dev.voidcraft-prime.com/download) with
   your invited tester account and download the `.mrpack` file. Use only the official website's pack;
   do not install a copy from another source. Do not unzip it.
3. In the Modrinth App, choose **New instance → Upload a modpack**, select the downloaded `.mrpack`,
   and confirm. This selects the local file; the pack is for invited testers and must not be published
   or shared. The app downloads Minecraft **1.20.1**, Fabric Loader **0.17.2**, Fabric API **0.92.6+1.20.1**, and
   Valkyrien Skies **2.4.11** from their official sources. The pack supplies the Voidcraft jar.
   Keep your internet connection on until the instance finishes installing.
4. Open the new Voidcraft instance's settings and select **Java and memory**. Set its memory
   allocation to **4096 MiB (4 GiB)** if your machine has enough free RAM. Save and launch the instance.
5. Choose **Multiplayer → Add Server**, enter `192.168.0.67:25565`, save, and join.

## Troubleshooting

- If the download page has no build or says your account is not invited, ask the test organizer for
  an invitation and the current release; do not download a jar from an unofficial mirror.
- If a version mismatch says to update your client, get the current pack from the official download
  page and import it as a new instance. If it says the server needs updating, tell the organizer the
  client and server versions shown in the message.
- If Minecraft reports incompatible mods, use the fresh instance from the pack and check its exact
  versions above. Avoid adding other mods until the unmodified instance works.
- Set **Options → Video Settings → Graphics** to **Fancy** or **Fast**. Viewscreens do not work in
  **Fabulous** mode. Shader packs and renderer modifications can have additional limits; test the
  unmodified instance first.
- If the server cannot be reached, verify you are on the test network and that the server is running.
  A private `192.168` address cannot be reached directly from the public internet.
