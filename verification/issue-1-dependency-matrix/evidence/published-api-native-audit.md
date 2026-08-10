# Published VS API and native audit evidence

This transcript supports the API, physics-backend, and native-packaging claims
in ADR-0001. It is separate from the Gradle classpath reports because the
Krunch native payload is embedded by the published VS/Core stack rather than
appearing as a separate resolved file on the final Loom classpath.

## Fixture and cleanup

- Audit date: 2026-08-10
- Host: Ubuntu 24.04.4 LTS, Linux 6.8.0-136-generic, x86-64, glibc 2.39
- JVM: OpenJDK 17.0.19
- Original audit scratch directory: `/tmp/voidcraft-issue1-physics.Daumay`
- Final positive/negative JNI reproduction scratch directory:
  `/tmp/voidcraft-native-repro-codex`
- Both paths were resolved and checked as dedicated `/tmp/voidcraft-*`
  directories before recursive removal. No downloaded audit artifact remains.

The environment used for the Gradle portion is archived separately in
[`linux-x86_64-jdk17/environment.txt`](linux-x86_64-jdk17/environment.txt).

## Exact release and artifact inputs

The tag lookup was:

```bash
git ls-remote --tags \
  https://github.com/ValkyrienSkies/Valkyrien-Skies-2.git \
  refs/tags/release/2.4.11
```

Result:

```text
9a09dd2609d482948f261a02c8103c1ba44ba5c1 refs/tags/release/2.4.11
```

Artifacts were fetched by exact URL, never Maven `latest`:

```bash
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/valkyrienskies-120-fabric/2.4.11/valkyrienskies-120-fabric-2.4.11.jar'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/valkyrienskies-120-fabric/2.4.11/valkyrienskies-120-fabric-2.4.11-sources.jar'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/valkyrienskies-120-fabric/2.4.11/valkyrienskies-120-fabric-2.4.11.pom'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/valkyrienskies-120-fabric/2.4.11/valkyrienskies-120-fabric-2.4.11.module'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/core/api/1.1.0+cf208d8b56/api-1.1.0+cf208d8b56-sources.jar'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/core/internal/1.1.0+cf208d8b56/internal-1.1.0+cf208d8b56-sources.jar'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/core/impl/1.1.0+cf208d8b56/impl-1.1.0+cf208d8b56.jar'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/physics_api/1.0.0+e0c015f294/physics_api-1.0.0+e0c015f294.jar'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/physics_api_krunch/1.0.0+69647b99c1/physics_api_krunch-1.0.0+69647b99c1.jar'
curl -fsSLO 'https://maven.valkyrienskies.org/org/valkyrienskies/physics_api_krunch/1.0.0+69647b99c1/physics_api_krunch-1.0.0+69647b99c1-sources.jar'
sha256sum ./*
```

Relevant SHA-256 output:

```text
5854dc163849f010e57a2b01e94c4c67127df07668bfb647735e07bc7e4c45d4  valkyrienskies-120-fabric-2.4.11.jar
1e2a03619cefae3f73fc2e68b13fc291aaade0f67915dfca9a8f0999ef3d87e2  valkyrienskies-120-fabric-2.4.11-sources.jar
86906997923c1897eb004b12ad700e51b4a2fa478b448296637611239af2777c  valkyrienskies-120-fabric-2.4.11.pom
30c5bb5088fab39385dbe03cc0ad43a8ab8e3b25c1710a923245c2f154926132  valkyrienskies-120-fabric-2.4.11.module
34dc37b09861469c27810a67586437bc6055fd2538d2e1c3f7a5524ecd94882d  api-1.1.0+cf208d8b56-sources.jar
a200d8db1b1f32be323de3255a028eeb4aa4fb2b2d1e8d2ea0f34deab6faba91  internal-1.1.0+cf208d8b56-sources.jar
10f3b920cfc7f4f016c79d7df7ecc6a54d58d88064ef920f6340299dc3e2afe9  impl-1.1.0+cf208d8b56.jar
c4cf0e6b2d16ee3a036f1333ae6a195f678fcb8af34a27dbaaaa905af87d482a  physics_api-1.0.0+e0c015f294.jar
e137e48eeb18638c08ddfec17e946a42ae1935011ae67d041e9504e6c7f7563a  physics_api_krunch-1.0.0+69647b99c1.jar
```

## Native inventory and ABI inspection

Commands:

```bash
mkdir extracted
cd extracted
jar xf ../physics_api_krunch-1.0.0+69647b99c1.jar
find . -maxdepth 1 -type f -printf '%f\n' | sort
file KrunchJni64.dll \
  libKrunchJni64.so libKrunchJniarm64.so \
  libKrunchJni64.dylib libKrunchJniarm64.dylib
readelf -d libKrunchJni64.so | grep NEEDED
readelf --version-info libKrunchJni64.so \
  | grep -o 'GLIBC_[0-9.]*' | sort -Vu
readelf -d libKrunchJniarm64.so | grep NEEDED
readelf --version-info libKrunchJniarm64.so \
  | grep -o 'GLIBC_[0-9.]*' | sort -Vu
```

Inventory and `file` output:

```text
KrunchJni64.dll
libKrunchJni64.dylib
libKrunchJni64.so
libKrunchJniarm64.dylib
libKrunchJniarm64.so
KrunchJni64.dll:         PE32+ executable (DLL) (GUI) x86-64, for MS Windows
libKrunchJni64.so:       ELF 64-bit LSB shared object, x86-64, dynamically linked
libKrunchJniarm64.so:    ELF 64-bit LSB shared object, ARM aarch64, dynamically linked
libKrunchJni64.dylib:    Mach-O 64-bit x86_64 dynamically linked shared library
libKrunchJniarm64.dylib: Mach-O 64-bit arm64 dynamically linked shared library
```

The Linux x86-64 binary's `DT_NEEDED` entries were `libm.so.6`, `libc.so.6`,
`ld-linux-x86-64.so.2`, `libpthread.so.0`, and `libdl.so.2`. The AArch64 binary
listed the same libraries except the explicit x86-64 loader. The greatest
versioned glibc symbol reported for both binaries was `GLIBC_2.17`. This is why
the ADR calls the packaged Linux payload glibc-based and does not claim direct
musl/Alpine support.

## JNI positive and negative probes

The final positive probe used a fresh JDK 17 JShell process and only the two
exact physics JARs:

```bash
printf '%s\n' \
  'import org.valkyrienskies.physics_api_krunch.KrunchBootstrap;' \
  'KrunchBootstrap.INSTANCE.loadNativeBinaries();' \
  '1 + 1' \
  '/exit' \
  | /usr/lib/jvm/java-17-openjdk-amd64/bin/jshell \
      --class-path 'physics_api_krunch-1.0.0+69647b99c1.jar:physics_api-1.0.0+e0c015f294.jar'
```

Relevant output:

```text
Welcome to JShell -- Version 17.0.19
KrunchPhysicsAPISharedLibraryLoader loading library KrunchJni
$3 ==> 2
```

The loader call returned normally. This proves a bare JNI load on this fixture;
it does not prove Minecraft, a dedicated server, a selected non-dummy backend,
or physics correctness.

The unsupported-architecture probe used a separate JVM:

```bash
printf '%s\n' \
  'import org.valkyrienskies.physics_api_krunch.KrunchBootstrap;' \
  'KrunchBootstrap.INSTANCE.loadNativeBinaries();' \
  '/exit' \
  | env JAVA_TOOL_OPTIONS=-Dos.arch=x86 \
      /usr/lib/jvm/java-17-openjdk-amd64/bin/jshell \
      --class-path 'physics_api_krunch-1.0.0+69647b99c1.jar:physics_api-1.0.0+e0c015f294.jar'
```

Relevant output:

```text
Picked up JAVA_TOOL_OPTIONS: -Dos.arch=x86
KrunchPhysicsAPISharedLibraryLoader loading library KrunchJni
Exception java.lang.RuntimeException: Couldn't load shared library 'libKrunchJni.so' for target: Linux, 32-bit
Caused by: java.lang.RuntimeException: Unable to read file for extraction: libKrunchJni.so
```

## Published source and bytecode inspection

The exact source/JAR inventories were inspected with these command forms:

```bash
jar tf valkyrienskies-120-fabric-2.4.11-sources.jar
jar tf api-1.1.0+cf208d8b56-sources.jar
jar tf internal-1.1.0+cf208d8b56-sources.jar
jar tf physics_api_krunch-1.0.0+69647b99c1-sources.jar
unzip -p api-1.1.0+cf208d8b56-sources.jar \
  'org/valkyrienskies/core/api/**/*.kt'
unzip -p internal-1.1.0+cf208d8b56-sources.jar \
  'org/valkyrienskies/core/impl/api_impl/config/ConfigPhysicsBackendType.kt'
unzip -p internal-1.1.0+cf208d8b56-sources.jar \
  'org/valkyrienskies/core/impl/config/PhysicsConfig.kt'
unzip -p physics_api_krunch-1.0.0+69647b99c1-sources.jar \
  'org/valkyrienskies/physics_api_krunch/shared_library_loader/KrunchPhysicsAPISharedLibraryLoader.java'
javap -classpath 'impl-1.1.0+cf208d8b56.jar:internal-1.1.0+cf208d8b56.jar' \
  -p -c 'org.valkyrienskies.core.impl.program.VSCoreImpl$Companion'
```

That inspection established the three exact backend enum values, Classic as
the configuration default, extraction search order, dummy-physics fallback,
and the stability/missing-surface statements in the ADR. The public signature
claims are independently executable: the four committed Java/Kotlin probes
compile in both locked matrices during `verifyMatrix`. Compilation is not used
as evidence for runtime lifecycle or backend semantics.
