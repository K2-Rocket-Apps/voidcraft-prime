# Contact arithmetic benchmark

Run `bash compare.sh` here on x86-64 Linux with JAVA_HOME pointing to JDK 17, g++ 14 and rustc 1.85 on PATH. Only this optional benchmark uses the native compilers. It builds the JNI shim in a new temporary directory and compares a fresh axial stroke against the Java model. This is a test of an isolated hot loop, with one batch call per language. There is no state carryover, tilt, broad phase, damage journal, network or world interaction.

* comparisons.csv records the original quiet Linux run.
* busy.csv records the original run with concurrent game testing.
* concurrent.csv is a repeat during the experimental underside Minecraft startup at low scheduler priority. The 16,384-evaluation p95 values were 73.81 ms Java, 49.16 ms C++ and 102.86 ms Rust. They include scheduling delays and cannot be used to predict dedicated-server ticks.

See [the ownership decision](../../../../docs/decisions/0182-destructive-contact-ownership.md) for scope and next steps.
