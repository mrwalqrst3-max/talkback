#!/usr/bin/env bash
# TalkBack OV: fail on Java library calls that do not exist on our minimum Android version (26).
#
# The service died on Android 12 because Collectors.toUnmodifiableSet, a Java 10 call that Android
# only provides from API 33, was shipped in a release APK. These patterns are the ones that have
# bitten us or are known to be above our floor. Anything matched here must be replaced with an
# equivalent that works on 26.
set -u

patterns=(
  'Collectors\.toUnmodifiable(Set|List|Map)'
  '\.collect\(Collectors\.toUnmodifiable'
  'Stream\.toList|\.stream\(\)\.toList\(\)'
  'java\.util\.Map\.entry\(|[^A-Za-z]Map\.entry\('
  'List\.copyOf\(|Set\.copyOf\(|Map\.copyOf\('
  '\bList\.of\(|\bSet\.of\(|\bMap\.of\(|\bMap\.ofEntries\('
  '\.strip\(\)|\.stripLeading\(\)|\.stripTrailing\(\)'
  '\.isBlank\(\)|\.repeat\(|\.lines\(\)'
  'Objects\.requireNonNullElse(Get)?\('
  'Optional[^;]*\.isEmpty\(\)'
)

status=0
for pattern in "${patterns[@]}"; do
  hits=$(grep -rnE "$pattern" --include=*.java --include=*.kt \
      talkback/src/main utils/src/main braille 2>/dev/null \
      | grep -v '^.*Immutable' \
      | grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|\*)' \
      | grep -v 'Strings\.repeat' || true)
  if [ -n "$hits" ]; then
    echo "NewApi-style call above API 26: /$pattern/"
    echo "$hits"
    status=1
  fi
done

if [ "$status" -eq 0 ]; then
  echo "No Java library calls above API 26 found."
fi
exit "$status"
