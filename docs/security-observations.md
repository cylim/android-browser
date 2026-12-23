# Security observations

What we saw Okapi and its engine do on a device, for the claims that no automated test can hold. Each entry gives the date, the build, the device and the method, so anyone can repeat it. Repeat an entry when GeckoView changes how it keys or stores the data the entry names ([engine-releases.md](engine-releases.md)).

## HSTS is kept for each Profile

- **Claim.** A site that asks to be reached only over HTTPS (HSTS) in one Profile is remembered for that Profile only. Another Profile can't read the mark (SPEC, "Profiles").
- **Seen.** 2026-12-24, emulator-5560 (Android 17, x86_64), debug build of `score/security` on GeckoView 162.
- **Method.** A temporary device test opened `https://github.com/` in a Tab of a Profile named `hsts-a`, waited 8 seconds, then read the engine's `SiteSecurityServiceState.bin` under the app's files folder.
- **Result.** The file held three HSTS entries, for `github.com`, `api.github.com` and `collector.github.com`. Each key ended in `^geckoViewUserContextId=gvctx6a726e792d70726f66696c652d687374732d61&partitionKey=%28https%2Cgithub.com%29`, which is Profile `hsts-a`'s session context. No entry lacked a context. The engine looks an entry up by the whole key, so a Profile with another context, such as `hsts-b` (`gvctx…2d62`), finds none of them.
- **Why no test.** GeckoView has no call that reads HSTS state. The tests that keep connections and HTTP sign-ins apart are `ProfileNetworkTest` ([SPEC](SPEC.md), "Profiles").
