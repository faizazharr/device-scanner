# Release Guide & Semantic Versioning 🚀

This document outlines the release workflow for **Device Scanner** using **Semantic Versioning (SemVer)** and automated GitHub Actions CI/CD.

---

## 📌 1. Semantic Versioning Standards (SemVer)

All release tags must follow:
```text
vMAJOR.MINOR.PATCH
```

- **`MAJOR` (`v1.0.0` → `v2.0.0`)**: Substantial architectural overhauls or breaking changes.
- **`MINOR` (`v1.0.0` → `v1.1.0`)**: New backwards-compatible features (e.g. new diagnostic modules, financial-lock checks, model specs, or packaging targets).
- **`PATCH` (`v1.0.0` → `v1.0.1`)**: Bug fixes, parser hardening, false-positive fixes, or documentation updates.

Keep `packageVersion` in [`build.gradle.kts`](build.gradle.kts) aligned with the tag version (without the leading `v`, e.g. `"1.1.0"`).

---

## ✅ 2. Pre-Release Checklist

1. Ensure `main` is clean, up to date, and CI is green:
   ```bash
   git checkout main
   git pull origin main
   ./gradlew test --rerun-tasks
   ```
2. Update `packageVersion` in [`build.gradle.kts`](build.gradle.kts).
3. Move entries from `[Unreleased]` into the new version section in [`CHANGELOG.md`](CHANGELOG.md).
4. Verify no sensitive files, real screenshots, or scan outputs are tracked (`git status`, `git ls-files docs/`).
5. Commit the version bump:
   ```bash
   git add build.gradle.kts CHANGELOG.md
   git commit -m "Release v1.1.0"
   git push origin main
   ```

---

## 🚀 3. Publish an Automated Release (GitHub Actions)

Create an annotated tag and push it to GitHub:

```bash
git tag -a v1.1.0 -m "Release v1.1.0"
git push origin v1.1.0
```

Once the tag is pushed, [`.github/workflows/release.yml`](.github/workflows/release.yml) automatically:
1. Runs on `macos-14` with JDK 17 (Temurin) and Gradle caching.
2. Runs `./gradlew test packageDmg`.
3. Generates a `SHA256SUMS.txt` checksum file for the built `.dmg`.
4. Publishes the `.dmg` installer and `SHA256SUMS.txt` to **GitHub Releases** with auto-generated release notes.

*(You can also trigger the workflow manually via **Actions → Release → Run workflow** by specifying a semantic version tag.)*

---

## 💻 4. Local Packaging (Optional)

To build and install locally on macOS:

```bash
# Build .app bundle (output: build/compose/binaries/main/app/Device Scanner.app)
./gradlew createDistributable

# Build .dmg installer (output: build/compose/binaries/main/dmg/)
./gradlew packageDmg
```
