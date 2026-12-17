# Releasing

After a successful Maven Central release:

1. Update the four Maven `<version>` tags in the root `README.md`
   (`tekniq-core`, `tekniq-cache`, `tekniq-jdbc`, `tekniq-rest`) to the
   just-released version. Use the released version, not the
   `-SNAPSHOT` version in `gradle.properties`.
2. Leave the Gradle `0.+` snippets unchanged.
3. Commit the change on a branch (not directly on `main`) and open a PR.
