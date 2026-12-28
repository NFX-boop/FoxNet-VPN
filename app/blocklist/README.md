# Backup for the Android ad blocker

`hosts.gz` is the unchanged `res/raw/blocklist.gz` from both FoxNet debug APKs
in [build 70](https://github.com/NFX-boop/FoxNet-VPN/actions/runs/51557262550).
It contains the [StevenBlack unified hosts list](https://github.com/StevenBlack/hosts)
dated 18 December 2026 UTC, with 91,974 domains in its header. Source notices
remain inside the archive. See also [LICENSE.txt](LICENSE.txt).

The build downloads the upstream list first. On network or validation failure,
or in Gradle offline mode, it checks the snapshot digest and copies the archive
to the generated Android resource. Only one list goes into the APK.

To refresh the snapshot, check the header, source attribution and rule count
in the new upstream list. Run `gzip -t` on the generated resource, copy it
here, update the expected SHA-256 in `app/build.gradle.kts` and record its
origin here. Verify with `./gradlew :app:downloadBlocklist --offline --rerun-tasks`
and compare the resulting resource with this snapshot.
