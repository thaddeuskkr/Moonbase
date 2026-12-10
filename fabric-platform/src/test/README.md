These tests run through Fabric Loader's JUnit integration on each Fabric target. Minecraft's
`PlayerList` is transformed by the production Moonbase mixin before its real broadcast methods run.
The server and recipients are mocks, so tests can assert that neither native logging nor player
delivery occurs without opening a network listener. Console, system, overlay, and lifecycle messages
exercise the surrounding paths as well.

The test-only dependency override removes SignedVelocity from the test runtime's requirements.
`ChatCoordinationMixin` models its `HEAD` injection at priority 1 and verifies that a decision is
consumed before Moonbase suppresses delivery. This catches an early `ALLOW_CHAT_MESSAGE` cancellation
that would otherwise strand decisions. It does not replace a gameplay test with real SignedVelocity
and authenticated clients. The override and probe are never included in release jars.

Run the Fabric release and compatibility tests.

```sh
./gradlew :fabric-1-21:test :fabric-26-all:test :fabric-26-2-compat:test :fabric-26-3-compat:test :fabric-26-4-compat:test
```
