# Publishing to Maven Central

The library ships from this repository as
`io.github.mbanucu:blackview-autostart`, an AAR with sources and javadoc, on
[Maven Central](https://central.sonatype.com/artifact/io.github.mbanucu/blackview-autostart).
`.github/workflows/publish.yml` owns the release; this page is the maintainer's
runbook.

## The pieces

| piece | what it is |
|---|---|
| `libs.versions.toml` `projectVersion` | the version a local `publish.sh` uses |
| the tag, `vX.Y.Z` | the version Central receives; it must equal `projectVersion` |
| `publish.sh` | builds the Gradle publication, signs and checksums every file, zips a Maven repository, and talks to the portal |
| `.github/workflows/publish.yml` | imports the key, runs `publish.sh` for one tag, and either stages or releases the deployment |
| `tests/run.sh` | the tag rule and the bundle contents, with a throwaway key and no network |

The bundle contains, under
`io/github/mbanucu/blackview-autostart/<version>/`:

```
blackview-autostart-<version>.aar
blackview-autostart-<version>.pom
blackview-autostart-<version>.module
blackview-autostart-<version>-sources.jar
blackview-autostart-<version>-javadoc.jar
```

and, for each of those five, a `.asc` signature and `.md5`, `.sha1`, `.sha256`
and `.sha512` checksums — including checksums for each `.asc`, which is 50 files
in total. Central validates the signatures, the POM and the namespace; the
modules and POM come from the Gradle publication, not a second build.

## One-time prerequisites

1. **Verified namespace.** Sign in to the [Central Portal](https://central.sonatype.com)
   with GitHub, open **Namespaces**, and verify `io.github.mbanucu`. Signing in
   with the GitHub account that owns the repository usually verifies it
   automatically. An unverified namespace fails every upload. This is the same
   namespace screenstream publishes under.
2. **A signing key on a keyserver.** Central checks each `.asc` against a public
   key it can fetch, so publish the public half:

   ```sh
   gpg --keyserver keyserver.ubuntu.com --send-keys <fingerprint>
   ```

   The CI key must have no passphrase, because GitHub secrets cannot hold an
   empty value and there is no terminal to ask. A protected key still works if
   `SIGNING_PASSWORD` is set; signing then uses gpg's loopback pinentry.
3. **The portal user token.** **Account → Generate User Token** gives a username
   and a password. They are not the portal login.
4. **The Actions secrets.** In **Settings → Secrets and variables → Actions**
   (or on the `maven` environment the job names):

   | secret | required | value |
   |---|---|---|
   | `SIGNING_KEY` | yes | `gpg --armor --export-secret-keys <fingerprint>` |
   | `SIGNING_PASSWORD` | no | the key's passphrase, if it has one |
   | `MAVEN_CENTRAL_USERNAME` | yes | the user token's username |
   | `MAVEN_CENTRAL_PASSWORD` | yes | the user token's password |

   The job fails before building, naming the missing secrets, if one is absent.
   No secret is echoed or written to a shell trace; the key is imported from
   stdin into a temporary `GNUPGHOME` with mode 700.

## Releasing

The workflow starts on a **published GitHub release** (mode `publish`) or on a
**manual dispatch** with `mode` = `stage` or `publish` and a tag. The tag may be
the dispatched ref or the `tag` input; on a release event it is
`github.event.release.tag_name`.

### First release: stage, inspect, publish

A first upload is worth looking at in the portal before the version is
permanent. A tag push does not trigger this workflow — only publishing a GitHub
release does — so:

1. Bump `projectVersion` in `gradle/libs.versions.toml` to the release version,
   merge it, and create the annotated tag:

   ```sh
   git tag -a v0.1.1 -m "blackview-autostart 0.1.1"
   git push origin v0.1.1
   ```

2. Dispatch **publish** with `mode: stage` and `tag: v0.1.1` (or dispatch from
   the tag itself). It uploads a `USER_MANAGED` deployment and prints its id in
   the job summary. Nothing is published yet.
3. A release-triggered run does upload and release in one job, so `--publish`
   waits for the deployment to reach `VALIDATED` before posting (a fresh upload
   is still validating for a few seconds; posting then is a 400). `--publish`
   also treats `PUBLISHED`/`PUBLISHING` as done and `FAILED` as a refusal.
   Check the deployment in the portal. When it reads `VALIDATED`, dispatch
   **publish** with `mode: publish` and the same tag. The upload step finds the
   existing deployment, releases it, and waits for `PUBLISHED` (bounded at
   1800 s; Central's own sync is most of it).
4. Create and publish the GitHub release for `v0.1.1`. The publish workflow runs
   again, finds the version already published, and does nothing. The
   `release-cli` workflow attaches `cli/autostart-allow.sh` and its `.sha256` to
   that release.

If the first stage looks wrong, delete the deployment in the portal and upload a
new one under the same tag. Nothing was permanent until the release step.

### Later releases

Publishing a GitHub release is enough: the workflow builds, uploads, releases
and waits. The tag, the release title and `projectVersion` are the same version,
and every artifact in the bundle carries that one version. The same release
event also attaches the CLI through `release-cli.yml`; it never writes to Maven
Central and never touches an earlier release.

### When a run fails

Re-run the same tag; the version is not spent until the deployment is
`PUBLISHED`:

- **Upload failed after validation** — `publish.sh --upload` reports the
  existing `VALIDATED` deployment instead of uploading a second one, and the
  publish mode releases it.
- **Already published** — `publish.sh --upload` prints
  `deployment: already-published`, and the run exits successfully without a
  second upload or a long wait.
- **Build or signing failed** — nothing reached Central. Fix it and re-run the
  same tag; a tag may move only before anything is published. Once a version is
  `PUBLISHED`, a fix is a new patch version.

## Immutable versions

Central never replaces or deletes a published version: `0.1.0` and `0.1.1` are
this content forever. Do not move or reuse a tag after its deployment is
`PUBLISHED`, and do not try to re-upload a changed artifact under the same
version. The workflow enforces a bare `X.Y.Z` because a suffix such as `-rc1`,
`-SNAPSHOT` or a fourth component would be refused or would publish something
the catalog never names.

`0.0.0-test` and similar versions can be signed and bundled locally, but
`publish.sh --upload` refuses them: an upload version is a release version.

## Checking without secrets

```sh
bash tests/run.sh
```

runs the tag-to-version table (`v0.1.0` accepted, `v1.2`, `1.2.3-rc1`, an empty
tag and leading zeros rejected) and a bundle test that creates a throwaway GPG
key in a temporary `GNUPGHOME`, signs fake artifacts, and checks the zip's
exact file set, every signature and every checksum. The same command runs in
`build.yml`, so a change to `publish.sh` cannot silently change what Central
would receive. A local bundle without Gradle:

```sh
ARTIFACT_DIR=lib/build/m2repo/io/github/mbanucu/blackview-autostart/0.1.1 \
  VERSION=0.1.1 bash publish.sh
```

## Consumers

`MBanucu/wireless-adb-keeper`
[#94](https://github.com/MBanucu/wireless-adb-keeper/issues/94) and
[#113](https://github.com/MBanucu/wireless-adb-keeper/issues/113) take this
library as a dependency. Pin `0.1.1` for ID-scoped matching: it pairs
`autoboot_item_title` with `autoboot_item_switch` and keeps the label/overlap
walk only as the fallback. `0.1.0` has the fallback alone.

`0.2.0` adds the outcome-reporting API (`apply()` + `AutostartOutcome`, see
[CHANGELOG.md](../CHANGELOG.md)): #113 can delete its own walker and still
return its synchronous `result=`/`error=` reply. It is additive over `0.1.1`,
so a consumer that only needs the fire-and-forget calls can stay on either.

```kotlin
dependencies {
    implementation("io.github.mbanucu:blackview-autostart:0.2.0")
}
```
