# Voidcraft Prime: ProGuard rules for the protected (renamed) mod jar.
# Issue #702, ADR-0162, VOIDCRAFT_PRIME_OBFUSCATION_PLAN.md sections 4 to 6.
#
# This file holds the posture and the rules that are not a list of classes.
# compatibility-inventory.pro beside it is generated from the code and holds
# every class kept by name. The Gradle task that runs ProGuard supplies
# -injars, -outjars, -libraryjars and -printmapping, so none of them appear
# here; ObfuscationInventoryTest fails if they do.

# ---- Posture: rename only -------------------------------------------------
# Shrinking would delete code reached only by Mixin or reflection, and
# optimisation would change method bodies Mixin injects into and timings the
# physics thread depends on. Neither is wanted (plan section 4.6).
-dontshrink
-dontoptimize
# A jar unpacked on a case-insensitive file system must not lose classes.
-dontusemixedcaseclassnames

# Read every library member, private and package-private ones included, so no
# reference or override is judged against a partial class. (Minecraft's
# access-widened members are resolved by :widenMinecraftJars, which gives
# ProGuard Minecraft as Fabric Loader runs it.)
-dontskipnonpubliclibraryclassmembers

# Keep the directory entries of the resource trees (resource lookups by directory
# work on the jar as they did), but not those of the class packages, which would
# list every original package name as an empty directory.
-keepdirectories META-INF,assets,assets/**,data,data/**,voidcraft,voidcraft/**

# No -dontwarn and no -ignorewarnings. An unresolved reference means the
# library path is incomplete, and with an incomplete library path ProGuard
# cannot see which methods override Minecraft's, so it would rename them.

# ---- Attributes ------------------------------------------------------------
# Record, PermittedSubclasses and Signature: RecordCodec and RecordJson read
#   records, sealed hierarchies and generic component types reflectively.
# *Annotation*: Mixin reads its (class-retention) annotations from bytecode.
# InnerClasses, EnclosingMethod: Class.getSimpleName of a nested class, which
#   RecordCodec writes as a sealed variant's name.
# NestHost, NestMembers: private access between nested classes (Java 11+).
# Exceptions: declared throws, read by reflection and by compilers.
# SourceFile (renamed) and LineNumberTable: crash reports carry line numbers
#   that ReTrace maps back with the private mapping.
# Not kept: LocalVariableTable, LocalVariableTypeTable, MethodParameters.
-keepattributes Record,PermittedSubclasses,Signature,*Annotation*,InnerClasses,EnclosingMethod
-keepattributes NestHost,NestMembers,Exceptions,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ---- Package prefix ----------------------------------------------------------
# BugRecorderLogTap.rootPackage() takes the first two names of its own package
# ("dev.voidcraft") to decide which screens and loggers are Voidcraft's own.
# Keeping that one package name keeps every renamed package under it.
-keeppackagenames dev.voidcraft

# ---- Enums -----------------------------------------------------------------
# Class.getEnumConstants and Enum.valueOf call values() by name. Enum constant
# names come from name(), a string, and are unaffected by field renaming.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ---- Calls woven into game classes ------------------------------------------
# VsTickWeaver writes calls to these methods by name into MinecraftServer and
# ServerLevel as they load, after ProGuard has run, so neither may be renamed.
-keep class dev.voidcraft.adapter.vs.profile.VsServerWork {
    public static void tickOpened();
    public static void tickClosed();
    public static void engineEnter();
    public static void engineLeave();
}

# ---- Backstops -------------------------------------------------------------
# The inventory lists every mixin by name; these catch a mixin or config
# plugin added without regenerating it (the inventory test fails as well).
-keep @org.spongepowered.asm.mixin.Mixin class * { *; }
-keep class * implements org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin { *; }
