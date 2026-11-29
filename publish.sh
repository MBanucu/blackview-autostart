#!/usr/bin/env bash
# Publishes io.github.mbanucu:blackview-autostart to Maven Central through the
# Central Portal's bundle upload. The portal accepts a zip laid out as a Maven
# repository, with a signature and four checksums beside every artifact; it
# needs no Maven or Gradle of its own.
#
#   bash publish.sh                     # build, sign, checksum, zip
#   bash publish.sh --upload            # ... and upload a USER_MANAGED deployment;
#                                       # prints "deployment: <id>", or
#                                       # "deployment: already-published"
#   bash publish.sh --status <id>       # how did deployment <id> go?
#   bash publish.sh --publish <id>      # release a validated, USER_MANAGED deployment
#   bash publish.sh --wait <id>...      # ... and block until every one is PUBLISHED
#   VERSION=0.1.0 PGP_KEY=0xABCD bash publish.sh
#   (VERSION defaults to gradle/libs.versions.toml's projectVersion.)
#
# The artifacts come from the Gradle publication, :lib's release publication in
# lib/build/m2repo. That is the only build this project has for the AAR, and it
# is the only layout that carries the .module a Gradle consumer reads, so there
# is no second build.sh route to drift from it.
#
# Environment:
#   VERSION            the version to publish (default: projectVersion in
#                      gradle/libs.versions.toml, or -Pversion for Gradle)
#   ARTIFACT_DIR       use these already-built artifacts instead of running
#                      Gradle; the tests set this to drive the bundle step
#                      without a JDK or network
#   OUT_DIR            where the bundle and its tree are written (default: ./out)
#   PGP_KEY            key to sign with (default: gpg's default secret key)
#   PGP_PASSPHRASE     the key's passphrase, for a key that has one; without it
#                      gpg tries to ask, which no piped shell can answer
#   CENTRAL_USERNAME   portal user token username   \  for every action that
#   CENTRAL_PASSWORD   portal user token password   /  talks to the portal; if
#                      unset, they are read from ~/.m2/settings.xml, server
#                      id "central"
#   SETTINGS           a different settings.xml to read that server from
#   CENTRAL_REPO       published repository checked before an upload, so a re-run
#                      reports what is already out instead of failing on it
#   WAIT_TIMEOUT       seconds --wait gives the portal (default 1800)
#   WAIT_INTERVAL      seconds between --wait polls (default 5)
#
# What Central checks, and where it comes from:
#   .aar, .pom, -sources.jar, -javadoc.jar   :lib:publishReleasePublicationToOutRepoRepository
#   .module (optional, from Gradle)          the same publication
#   .asc for every file above                gpg; the public key must be on a
#                                            keyserver Central can reach
#   .md5 .sha1 .sha256 .sha512 for each      sha*sum, over the file and its .asc
#   a verified namespace                     one-time, in the portal, for
#                                            io.github.mbanucu
#
# A version number is permanent on Central: once published, 0.1.0 belongs to
# this content forever. Publishing a fix means a new version.
#
# This runs on macOS's bash 3.2 and on Termux as well as on a Linux runner:
# only indexed arrays and no process substitution are used here.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
version=${VERSION:-$(sed -n 's/^projectVersion *= *"\([^"]*\)".*/\1/p' \
    "$here/gradle/libs.versions.toml")}
if [ -z "$version" ]; then
    echo "no VERSION, and no projectVersion in gradle/libs.versions.toml" >&2
    exit 2
fi
group=io.github.mbanucu
artifact_id=blackview-autostart
portal=${PORTAL:-https://central.sonatype.com}
# Where a published version is readable without a token. A version is permanent,
# so this is also how a re-run knows there is nothing left to do.
central_repo=${CENTRAL_REPO:-https://repo1.maven.org/maven2}
out=${OUT_DIR:-$here/out}
bundle=$out/$artifact_id-$version-bundle.zip
tree=$out/bundle
action=${1:-bundle}
settings=${SETTINGS:-$HOME/.m2/settings.xml}

# The token is a secret, and a secret on a command line is a secret in the shell
# history: read it from Maven's settings.xml, which is where a machine that runs
# `mvn deploy` keeps the same credential anyway.
read_credentials() {
    if [ -n "${CENTRAL_USERNAME:-}" ] && [ -n "${CENTRAL_PASSWORD:-}" ]; then
        echo "token: from the environment" >&2
        return 0
    fi
    [ -f "$settings" ] || return 1
    local pair
    pair=$(python3 - "$settings" <<'EOF'
import sys, xml.etree.ElementTree as ET
for server in ET.parse(sys.argv[1]).getroot().iter():
    if server.tag.split('}')[-1] != 'server':
        continue
    fields = {c.tag.split('}')[-1]: (c.text or '').strip() for c in server}
    if fields.get('id') == 'central' and fields.get('username') and fields.get('password'):
        print(fields['username'])
        print(fields['password'])
        break
EOF
)
    [ -n "$pair" ] || return 1
    CENTRAL_USERNAME=$(printf '%s\n' "$pair" | sed -n 1p)
    CENTRAL_PASSWORD=$(printf '%s\n' "$pair" | sed -n 2p)
    echo "token: $settings, server 'central'" >&2
}

if [ "$action" = --status ] || [ "$action" = --publish ] || [ "$action" = --wait ]; then
    if [ "$action" = --wait ]; then
        # One or more ids. A release watches its deployment in one loop rather
        # than one wait per id, so a second artifact costs the slower deployment
        # instead of the sum of two waits.
        shift
        ids=("$@")
        if [ "${#ids[@]}" -lt 1 ]; then
            echo "usage: bash $0 --wait <id> [<id>...]" >&2
            exit 2
        fi
    else
        id=${2:?deployment id}
    fi
    read_credentials || {
        echo "no token: set CENTRAL_USERNAME/CENTRAL_PASSWORD, or add a server" >&2
        echo "named 'central' to $settings" >&2
        exit 1
    }
    auth=$(printf '%s:%s' "$CENTRAL_USERNAME" "$CENTRAL_PASSWORD" | base64 | tr -d '\n')

    # A USER_MANAGED deployment that reached VALIDATED waits for exactly this:
    # a POST to the deployment itself. 204 means it is now PUBLISHING.
    release() {
        local target=$1
        curl --fail --silent --show-error -X POST -H "Authorization: Bearer $auth" \
            "$portal/api/v1/publisher/deployment/$target"
    }

    # /publisher/status answers 500 for deployments it has, so read the list:
    # the deployment's own GET is for the portal's UI, not for this question.
    # The program comes from -c, not stdin: stdin is the JSON being parsed.
    status() {
        local want=$1
        local listed
        listed=$(curl --fail --silent --show-error -H "Authorization: Bearer $auth" \
            "$portal/api/v1/publisher/deployments")
        printf '%s' "$listed" | python3 -c "
import json, sys
want = sys.argv[1]
data = json.load(sys.stdin)
items = data if isinstance(data, list) else data.get('deployments') or []
for item in items:
    if item.get('deploymentId') == want:
        print(json.dumps({k: item.get(k) for k in
                          ('deploymentName', 'deploymentState', 'createTimestamp')}))
        break
else:
    sys.exit('no deployment ' + want)
" "$want"
    }

    if [ "$action" = --publish ]; then
        # A release-triggered run uploads and releases in the same jobs: the POST
        # is only accepted after validation, and a fresh upload is still
        # VALIDATING for a few seconds. Posting straight away returned 400 on
        # 0.1.1 (run 46301606645), which reads like a token problem. Wait for
        # VALIDATED first, and treat the two post-release states as done.
        deadline=$((SECONDS + ${VALIDATE_TIMEOUT:-600}))
        interval=${VALIDATE_INTERVAL:-5}
        while :; do
            fields=$(status "$id" | python3 -c '
import json, sys
item = json.load(sys.stdin)
print((item.get("deploymentState") or "UNKNOWN"),
      (item.get("deploymentName") or "-"))
')
            state=${fields%% *}
            name=${fields#* }
            case "$state" in
                VALIDATED)
                    release "$id"
                    echo "deployment $id is publishing ($name)"
                    exit 0
                    ;;
                PUBLISHED|PUBLISHING)
                    echo "deployment $id is already $state ($name)"
                    exit 0
                    ;;
                FAILED)
                    echo "deployment $id FAILED validation; nothing was published: $name" >&2
                    echo "the portal lists the errors for this deployment" >&2
                    exit 1
                    ;;
            esac
            if [ $((SECONDS)) -ge "$deadline" ]; then
                echo "deployment $id is still $state after ${VALIDATE_TIMEOUT:-600}s" >&2
                echo "check it with: bash $0 --status $id" >&2
                exit 1
            fi
            echo "deployment $id: $state"
            sleep "$interval"
        done
    fi
    if [ "$action" = --status ]; then
        status "$id"
        exit 0
    fi

    # --wait: a version is only usable once its deployment reads PUBLISHED, and a
    # re-run whose version already is PUBLISHED must report that instead of
    # spinning until the timeout. So every state has an answer: release a
    # VALIDATED deployment (the same POST --publish makes), keep polling the
    # transient ones, and stop on the two that are final. With more than one id
    # every id is polled each turn and the loop ends only when all are PUBLISHED.
    # 1800 s is at least twice the worst wait observed for this account (a
    # Maven deployment took 566 s from VALIDATED to PUBLISHED). Nearly all of
    # that is Central syncing, which is the slowest part of the portal and not
    # something this loop can hurry; a slower day must not fail a release that
    # is publishing correctly. A 5 s interval makes each state change cost one
    # poll instead of a fixed 15 s, while a whole wait is still only a few dozen
    # requests.
    count=${#ids[@]}
    # Parallel arrays rather than a map: this script also runs on macOS's bash
    # 3.2 and on Termux, where associative arrays are not available.
    states=()
    index=0
    while [ "$index" -lt "$count" ]; do
        states[$index]=UNKNOWN
        index=$((index + 1))
    done
    started=$SECONDS
    wait_for=${WAIT_TIMEOUT:-1800}
    delay=${WAIT_INTERVAL:-5}
    while :; do
        index=0
        remaining=0
        while [ "$index" -lt "$count" ]; do
            id=${ids[$index]}
            previous=${states[$index]}
            fields=$(status "$id" | python3 -c '
import json, sys
item = json.load(sys.stdin)
print((item.get("deploymentState") or "UNKNOWN"),
      (item.get("deploymentName") or "-"))
')
            state=${fields%% *}
            name=${fields#* }
            states[$index]=$state
            case "$state" in
                PUBLISHED)
                    if [ "$previous" != PUBLISHED ]; then
                        echo "deployment $id is PUBLISHED after $((SECONDS - started))s ($name)"
                    fi
                    ;;
                FAILED)
                    echo "deployment $id FAILED validation; nothing was published: $name" >&2
                    exit 1
                    ;;
                VALIDATED)
                    echo "deployment $id is VALIDATED; releasing it"
                    release "$id"
                    ;;
                *)
                    echo "deployment $id: $state"
                    ;;
            esac
            [ "$state" = PUBLISHED ] || remaining=$((remaining + 1))
            index=$((index + 1))
        done
        if [ "$remaining" -eq 0 ]; then
            exit 0
        fi
        if [ $((SECONDS - started)) -ge "$wait_for" ]; then
            index=0
            while [ "$index" -lt "$count" ]; do
                id=${ids[$index]}
                state=${states[$index]}
                if [ "$state" != PUBLISHED ]; then
                    echo "deployment $id is still $state after $((SECONDS - started))s" >&2
                    echo "check it with: bash $0 --status $id" >&2
                fi
                index=$((index + 1))
            done
            echo "it may still be publishing; this is not a failed release" >&2
            exit 1
        fi
        sleep "$delay"
    done
fi

# --- a version is permanent ----------------------------------------------------
# A re-run must not upload a bundle Central already has: the portal rejects the
# duplicate and the run fails on a release that is already live, which is the
# likely retry after the other half of a release failed.
#
# The portal's deployment list answers immediately and needs the token; the
# published repository answers without one but mirrors a publish minutes late.
# So ask the portal first and fall back to the repository, before spending a
# build either way.
if [ "$action" = --upload ]; then
    # The same rule the workflow uses, so a manual upload cannot spend a version
    # Central will refuse (or one that is not a release version).
    if ! release_version=$(bash "$here/tools/tag-version.sh" "v$version" 2>/dev/null) \
            || [ "$release_version" != "$version" ]; then
        echo "VERSION=$version is not a bare major.minor.patch; Central refuses" >&2
        echo "anything else, and a version is permanent. See tools/tag-version.sh." >&2
        exit 2
    fi
    deployment_name=$artifact_id-$version
    existing_id=""
    existing_state=""
    if read_credentials >/dev/null 2>&1; then
        token=$(printf '%s:%s' "$CENTRAL_USERNAME" "$CENTRAL_PASSWORD" | base64 | tr -d '\n')
        found=$(curl --fail --silent --show-error \
            -H "Authorization: Bearer $token" \
            "$portal/api/v1/publisher/deployments" | python3 -c '
import json, sys
want = sys.argv[1]
data = json.load(sys.stdin)
items = data if isinstance(data, list) else data.get("deployments") or []
for item in items:
    if item.get("deploymentName") == want:
        print(item.get("deploymentId"), item.get("deploymentState"))
        break
' "$deployment_name" || true)
        existing_id=${found%% *}
        existing_state=${found#* }
    fi
    case "$existing_state" in
        PUBLISHED|PUBLISHING)
            echo "== $artifact_id $version: $existing_state as deployment $existing_id =="
            echo "deployment: already-published"
            exit 0
            ;;
        VALIDATED)
            # Uploaded and validated by an earlier run that never released it:
            # hand the deployment back so --wait can finish the job.
            echo "== $artifact_id $version: VALIDATED as deployment $existing_id, not uploading again =="
            echo "deployment: $existing_id"
            exit 0
            ;;
    esac
    if [ -z "$existing_state" ]; then
        code=$(curl --silent --output /dev/null --max-time 20 \
            --write-out '%{http_code}' \
            "$central_repo/${group//.//}/$artifact_id/$version/$artifact_id-$version.pom" || true)
        if [ "$code" = 200 ]; then
            echo "== $artifact_id $version: already published, nothing to upload =="
            echo "deployment: already-published"
            exit 0
        fi
    fi
fi

for tool in gpg md5sum sha1sum sha256sum sha512sum python3; do
    command -v "$tool" >/dev/null || { echo "missing $tool" >&2; exit 1; }
done

# --- the artifacts -------------------------------------------------------------
# The Gradle publication writes five or six files: the POM, the AAR, sources,
# javadoc, and (Gradle metadata) the .module a Gradle consumer reads instead of
# inferring the artifact from the POM's <packaging>. ARTIFACT_DIR skips the build
# so the bundle step can be tested with a fake AAR and POM.
if [ -n "${ARTIFACT_DIR:-}" ]; then
    src=$ARTIFACT_DIR
    echo "== $artifact_id $version: artifacts from $src =="
else
    echo "== $artifact_id $version: gradle =="
    bash "$here/gradlew" --no-daemon --console=plain \
        :lib:publishReleasePublicationToOutRepoRepository -Pversion="$version"
    src=$here/lib/build/m2repo/${group//.//}/$artifact_id/$version
fi

files_in=()
for name in "$artifact_id-$version.pom" "$artifact_id-$version.aar" \
        "$artifact_id-$version-sources.jar" "$artifact_id-$version-javadoc.jar"; do
    [ -f "$src/$name" ] || { echo "missing artifact: $src/$name" >&2; exit 1; }
    files_in+=("$src/$name")
done
if [ -f "$src/$artifact_id-$version.module" ]; then
    files_in+=("$src/$artifact_id-$version.module")
fi

# --- sign, checksum, lay out as a repository -----------------------------------
# Central's validation reads this tree; the zip's first entry is io/, not a
# wrapper directory.
rm -rf "$tree"
dir=$tree/${group//.//}/$artifact_id/$version
mkdir -p "$dir" "$out"

# A passphrase in the environment means signing can be non-interactive. Without
# one, gpg must be left free to ask pinentry, so --batch is not passed: in a
# terminal that works, in a pipe it fails loudly rather than signing with nothing.
sign=(--yes)
if [ -n "${PGP_KEY:-}" ]; then
    sign+=(-u "$PGP_KEY")
fi
if [ -n "${PGP_PASSPHRASE:-}" ]; then
    sign+=(--batch --pinentry-mode loopback --passphrase-fd 3)
fi
created=0
for file in "${files_in[@]}"; do
    cp "$file" "$dir/$(basename "$file")"
    created=$((created + 1))
done

echo "== $artifact_id $version: signing $created files =="
for file in "$dir"/*; do
    gpg --armor --detach-sign "${sign[@]}" "$file" 3<<<"${PGP_PASSPHRASE:-}"
    # A signature nobody can verify is worse than none: check it here, while
    # the key is still in this machine's keyring.
    gpg --batch --verify "$file.asc" "$file" >/dev/null 2>&1 || {
        echo "the signature on $(basename "$file") does not verify" >&2
        exit 1
    }
done

echo "== $artifact_id $version: checksums =="
for file in "$dir"/*; do
    for algorithm in md5 sha1 sha256 sha512; do
        "${algorithm}sum" "$file" | cut -d' ' -f1 > "$file.$algorithm"
    done
done

python3 - "$tree" "$bundle" <<'EOF'
import os, sys, zipfile
root, bundle = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(bundle, 'w', zipfile.ZIP_DEFLATED) as z:
    for base, _, files in os.walk(root):
        for name in sorted(files):
            path = os.path.join(base, name)
            z.write(path, os.path.relpath(path, root))
EOF

count=$(find "$dir" -maxdepth 1 -type f | wc -l)
echo "built $bundle ($count files, $(wc -c < "$bundle") bytes)"

if [ "$action" != --upload ]; then
    cat <<EOF

To publish this:
  1. Namespace: io.github.mbanucu verified at $portal (once, in the browser;
     signing in with GitHub usually verifies it automatically).
  2. Signing key: the key's public half on a keyserver, or Central rejects the
     signatures:
         gpg --keyserver keyserver.ubuntu.com --send-keys \$(gpg --list-secret-keys --with-colons | awk -F: '/^sec/ {print \$5; exit}')
  3. Upload, with the user token from $portal -> Account:
         CENTRAL_USERNAME=... CENTRAL_PASSWORD=... bash $0 --upload
     Or upload $bundle by hand on the portal's Publish page.
     To keep the token off the command line, put it in $settings:
         <server><id>central</id><username>...</username><password>...</password></server>
  Publishing is manual by default (publishingType USER_MANAGED): the upload
  validates, then waits for you to press Publish, or for:
         bash $0 --publish <id> && bash $0 --wait <id>
EOF
    exit 0
fi

read_credentials || {
    echo "no token: set CENTRAL_USERNAME/CENTRAL_PASSWORD, or add a server" >&2
    echo "named 'central' to $settings; see the steps above" >&2
    exit 1
}
auth=$(printf '%s:%s' "$CENTRAL_USERNAME" "$CENTRAL_PASSWORD" | base64 | tr -d '\n')
echo "== $artifact_id $version: uploading =="
response=$(curl --fail --silent --show-error \
    -H "Authorization: Bearer $auth" \
    -F "bundle=@$bundle;filename=$artifact_id-$version-bundle.zip" \
    "$portal/api/v1/publisher/upload?name=$artifact_id-$version&publishingType=USER_MANAGED")
echo "deployment: $response"
echo
echo "validation takes a few minutes; check it with:"
echo "  CENTRAL_USERNAME=... CENTRAL_PASSWORD=... bash $0 --status $response"
echo "then press Publish on $portal, or release it with:"
echo "  bash $0 --publish $response && bash $0 --wait $response"
