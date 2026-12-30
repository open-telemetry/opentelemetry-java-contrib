#!/bin/bash -e



grep "val baseVersion = " version.gradle.kts | grep -Eo "[0-9]+\.[0-9]+\.[0-9]+"
