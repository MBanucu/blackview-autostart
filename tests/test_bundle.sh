#!/usr/bin/env bash
# The bundle step without Gradle, a JDK or the network: fake artifacts in a
# temporary directory, a throwaway GPG key in a temporary GNUPGHOME, then check
# what Central's validation would read: the repository layout, one .asc per
# file, and the four checksums.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
version=9.9.9
artifact=blackview-autostart
group_path=io/github/mbanucu
work=$(mktemp -d "${TMPDIR:-/tmp}/blackview-autostart-bundle.XXXXXX")
cleanup() {
    # The test key lives here and nowhere else; remove it with the rest.
    gpgconf --homedir "$work/gnupg" --kill all >/dev/null 2>&1 || true
    rm -rf "$work"
}
trap cleanup EXIT

export GNUPGHOME="$work/gnupg"
mkdir -p "$GNUPGHOME" "$work/artifacts"
chmod 700 "$GNUPGHOME"
unset PGP_PASSPHRASE || true

# A throwaway signing key: this never touches the real keyring, and its
# fingerprint cannot sign a real release.
gpg --batch --pinentry-mode loopback --passphrase '' \
    --quick-generate-key "$artifact tests <tests@example.invalid>" rsa2048 sign never \
    >/dev/null 2>&1
# Read the whole listing first: awk exits at the first fpr, and with pipefail a
# closed pipe would report gpg's SIGPIPE as the failure instead.
keys=$(gpg --list-secret-keys --with-colons)
fpr=$(printf '%s\n' "$keys" | awk -F: '/^fpr/ {print $10; exit}')
[ -n "$fpr" ] || { echo "the throwaway key has no secret material" >&2; exit 1; }

# What the Gradle publication writes, faked: a POM, an AAR, sources, javadoc
# and the Gradle .module.
for suffix in .pom .aar .module -sources.jar -javadoc.jar; do
    printf 'not a real %s, the bundle step only copies it\n' "$suffix" \
        > "$work/artifacts/$artifact-$version$suffix"
done

echo "== bundling fake artifacts with a throwaway key $fpr =="
ARTIFACT_DIR="$work/artifacts" OUT_DIR="$work/out" VERSION="$version" \
    PGP_KEY="$fpr" bash "$root/publish.sh" >"$work/bundle.log" 2>&1 \
    || { cat "$work/bundle.log" >&2; exit 1; }

bundle=$work/out/$artifact-$version-bundle.zip
[ -f "$bundle" ] || { echo "no bundle at $bundle" >&2; exit 1; }
unzip -q "$bundle" -d "$work/tree"
dir=$work/tree/$group_path/$artifact/$version

# The zip is a Maven repository: the first entry is the group's first directory,
# not a wrapper directory named after the bundle.
entries=$(unzip -Z1 "$bundle")
first=$(printf '%s\n' "$entries" | sed -n 1p)
case "$first" in
    io/*) ;;
    *) echo "the bundle's first entry is '$first', expected io/..." >&2; exit 1 ;;
esac

# Every artifact file, its signature, and the four checksums Central reads, for
# the signature as well as the file. A .module is optional in general but the
# Gradle publication always writes one.
artifacts=()
for suffix in .aar .pom .module -sources.jar -javadoc.jar; do
    artifacts+=("$artifact-$version$suffix")
done
expected="$work/expected.txt"
: >"$expected"
for name in "${artifacts[@]}"; do
    [ -f "$dir/$name" ] || { echo "missing $name in the bundle" >&2; exit 1; }
    [ -f "$dir/$name.asc" ] || { echo "missing $name.asc in the bundle" >&2; exit 1; }
    for file in "$name" "$name.asc"; do
        printf '%s\n' "$group_path/$artifact/$version/$file" >>"$expected"
        for algorithm in md5 sha1 sha256 sha512; do
            [ -f "$dir/$file.$algorithm" ] \
                || { echo "missing $file.$algorithm in the bundle" >&2; exit 1; }
            printf '%s\n' "$group_path/$artifact/$version/$file.$algorithm" >>"$expected"
        done
    done
done
sort -o "$expected" "$expected"
printf '%s\n' "$entries" | sort >"$work/actual.txt"
if ! diff -u "$expected" "$work/actual.txt"; then
    echo "the bundle's file set is not five artifacts with one .asc and four" >&2
    echo "checksums each, and the same for every .asc" >&2
    exit 1
fi
echo "the bundle has $(wc -l <"$work/actual.txt") files: 5 artifacts, 5 signatures, 40 checksums"

# The signature has to verify against the artifact it signs, not just exist.
for name in "${artifacts[@]}"; do
    gpg --batch --verify "$dir/$name.asc" "$dir/$name" >/dev/null 2>&1 \
        || { echo "the signature on $name does not verify" >&2; exit 1; }
done
echo "all 5 signatures verify"

# Each checksum names the digest of the file beside it, for the artifacts and
# for their signatures.
for name in "${artifacts[@]}"; do
    for file in "$name" "$name.asc"; do
        for algorithm in md5 sha1 sha256 sha512; do
            got=$("${algorithm}sum" "$dir/$file" | cut -d' ' -f1)
            want=$(cat "$dir/$file.$algorithm")
            [ "$got" = "$want" ] || {
                echo "$file.$algorithm is $want, ${algorithm}sum says $got" >&2
                exit 1
            }
        done
    done
done
echo "all 40 checksums match the files they name"

# A missing artifact is a failure before signing, not a bundle with a hole.
rm "$work/artifacts/$artifact-$version-javadoc.jar"
if ARTIFACT_DIR="$work/artifacts" OUT_DIR="$work/out-missing" \
        VERSION="$version" PGP_KEY="$fpr" bash "$root/publish.sh" \
        >"$work/missing.log" 2>&1; then
    echo "a missing javadoc jar was bundled anyway" >&2
    exit 1
fi
grep -q 'missing artifact' "$work/missing.log" || {
    echo "a missing javadoc jar failed without naming it" >&2
    cat "$work/missing.log" >&2
    exit 1
}
echo "a missing artifact fails with the artifact's path"

# An upload version is a release version: the bundle above would be refused
# before any network call, and no token is needed for that check.
if ARTIFACT_DIR="$work/artifacts" OUT_DIR="$work/out-rc" \
        VERSION=1.2.3-rc1 bash "$root/publish.sh" --upload \
        >"$work/upload.log" 2>&1; then
    echo "1.2.3-rc1 was offered to the portal" >&2
    exit 1
fi
grep -q 'not a bare major.minor.patch' "$work/upload.log" || {
    echo "a suffixed version failed without explaining why" >&2
    cat "$work/upload.log" >&2
    exit 1
}
echo "a suffixed version is refused before any upload"

echo "bundle test passed"
