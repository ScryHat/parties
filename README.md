# ScryHat Parties

Minecraft 26.2 parties, shared mob XP and a client roster with health and effects.
Install the matching loader JAR on the server and clients for the full HUD and
private XP visuals. Fabric also requires Fabric API 0.156.0+26.2.

Operators: `/groupExp groupCreate red`, `/groupExp groupJoin red <player>`,
`/groupExp groupLeave <player>`, `/groupExp groupDelete red`. Each client can
toggle effects with `/groupExpClient effects on` or `/groupExpClient effects off`.
Eligible nearby members share the final mob reward (default radius 128 blocks).
Unshared drops follow vanilla behavior.

**Migration:** Stop the server and back up the world. Remove standalone Group
Experience and replace any host that embeds it before installing Parties.
Do not run two XP handlers. Keep `data/groupexp/groups.dat`, `data/groupexp/private_xp.dat`
and `config/groupexp-{server,client}.properties` in place. The `groupexp` network
channels and saved data IDs are unchanged; the loader ID is `scryhat_parties`.

Optional integrations can call `com.scryhat.parties.Parties.sameParty(ServerPlayer,
LivingEntity)` on the server thread. It reads current membership and returns false
without an active runtime. The integrating mod owns any ally callback registration.

With JDK 25 installed, run `./gradlew :fabric:build :neoforge:build`
(`gradlew.bat :fabric:build :neoforge:build` on Windows). Use the JAR for
your loader from `fabric/build/libs/` or `neoforge/build/libs/`, not both.

## Releases

Parties is unpublished. Branch and pull request builds are read-only. On pushes
to `main`, the same Java 25 build and tests must pass for both Fabric and
NeoForge before the shared ScryHat publisher runs.

Only an intentional root `release.json` requests publication. Leave it absent
for ordinary changes. For a release, include exactly `version`, `channel` and
a plain-text `changelog`. Use `x.y.z` for `stable` or `x.y.z-beta.N` for `beta`.
In the same change, set the subprojects' `version` in the root `build.gradle`
to match `release.json` exactly. Both JAR descriptors must contain that version;
the publisher does not inject it. Neither a version change alone nor a tag
publishes a mod.

Group Experience code and tests retain their [MIT notice](LICENSE-group-exp),
also included in each JAR. Other code remains all rights reserved.
