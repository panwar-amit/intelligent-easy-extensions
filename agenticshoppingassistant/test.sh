#!/bin/bash
# Runs the tests of this extension with the libraries of a local SAP Commerce, which does not have to run.
#   HYBRIS_HOME=/path/to/hybris ./test.sh
set -euo pipefail
cd "$(dirname "$0")"
: "${HYBRIS_HOME:?Set HYBRIS_HOME to the hybris folder of your SAP Commerce installation, built and with the Easy Extension Framework}"
P=$HYBRIS_HOME/bin/platform
# The list of libraries is too long for a command line
args=$(mktemp); trap 'rm -f "$args"' EXIT
{
  printf -- '-cp\n"src/main/groovy:src/test/groovy:%s/ext/core/resources' "$P"
  find -L "$P/bootstrap/bin" "$P/tomcat/lib/servlet-api.jar" "$P/lib" "$P/ext" \
    "$HYBRIS_HOME/bin/modules/api-registry" "$HYBRIS_HOME/bin/modules/base-commerce" "$HYBRIS_HOME/bin/custom" \
    \( -name node_modules -o -name webroot -o -name src -o -name testsrc -o -name .git \) -prune -o \
    \( -name '*.jar' -o \( -type d -name classes -prune \) \) -print | while read -r f; do printf ':%s' "$f"; done
  printf '"\n'
} > "$args"
failed=0
for t in $(cd src/test/groovy && find . -name '*Test.groovy' | sort); do
  # Groovy ends with 0 even if a test fails, so its last line decides
  java -Xshare:off -XX:+EnableDynamicAgentLoading "@$args" groovy.ui.GroovyMain "src/test/groovy/$t" 2>&1 | tee /dev/stderr | grep -q 'Failures: 0,' || failed=1
done
exit $failed
