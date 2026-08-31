# Empty on purpose.
#
# `isMinifyEnabled = false` for release, so nothing here is applied today. The
# file exists because build.gradle.kts references it, and a missing file is a
# trap for whoever turns minification on: Room, WorkManager and Glance all
# resolve classes reflectively and would need keep rules here first.
