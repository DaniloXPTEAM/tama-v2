# Habitat JVM lane

Runs the real controller, motion, needs, progression, rewards, and local lifecycle logic without an Android SDK. Use the same JDK, Kotlin, JUnit 4, Hamcrest, and kotlinx.coroutines versions as the adjacent host lanes. Point `TAMA_JARS_DIR` at the local jars and set `COROUTINES_JAR`; `JUNIT_JAR` and `HAMCREST_JAR` can override the default filenames.

```sh
bash tests/host_android/habitat/run.sh
```

This includes the pane-handoff order that can interrupt a hatch: attach the new pane before disposing the old one, reject a late completion from the old pane, and do not hatch twice. It does not run Compose, Android preferences, asset decoding on device, or a physical visual review. Run the approved-media audit separately with `python scripts/android/audit-pip-f1.py`.
