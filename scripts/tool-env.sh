#!/usr/bin/env bash
# Source this file to use optional project-local tools; installed system tools also work.
PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
for tool_dir in "$PROJECT_ROOT"/.tools/jdk-*/Contents/Home; do
  if [ -x "$tool_dir/bin/java" ]; then export JAVA_HOME="$tool_dir"; export PATH="$tool_dir/bin:$PATH"; break; fi
done
for tool_dir in "$PROJECT_ROOT"/.tools/node-*/bin "$PROJECT_ROOT"/.tools/apache-maven-*/bin; do
  if [ -d "$tool_dir" ]; then export PATH="$tool_dir:$PATH"; fi
done

