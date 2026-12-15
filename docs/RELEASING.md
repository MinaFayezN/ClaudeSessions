# Release Process

**Claude Sessions** uses an automated GitHub Actions release pipeline modeled after JetBrains Marketplace best practices.

## Automated Workflows

1. **Continuous Integration (`.github/workflows/build.yml`)**
   - Runs on every push to `main` and every pull request.
   - Executes `build`, `test`, `verifyPlugin` (strict 5-level check), and prepares a draft GitHub Release on `main` pushes with the built `ClaudeSessions-<version>.zip`.
2. **Marketplace Publishing (`.github/workflows/release.yml`)**
   - Triggered automatically when a GitHub Release is published.
   - Signs and publishes the plugin to JetBrains Marketplace via `./gradlew publishPlugin`.
3. **Dependency Maintenance (`.github/dependabot.yml`)**
   - Weekly grouped updates for Gradle dependencies and GitHub Actions.
   - Every Dependabot PR runs the full `build` + `test` + `verifyPlugin` CI gate before merging.

## Required Repository Secrets (for Marketplace Publishing)

Configure these four secrets in **GitHub → Settings → Secrets and variables → Actions**:
- `PUBLISH_TOKEN` — JetBrains Marketplace permanent publish token
- `CERTIFICATE_CHAIN` — Plugin signing certificate chain (PEM)
- `PRIVATE_KEY` — Plugin signing private key (PEM)
- `PRIVATE_KEY_PASSWORD` — Password for the signing private key

## Cutting a New Release

1. Update `version` in `gradle.properties`.
2. Move items from `[Unreleased]` to the new version section in `CHANGELOG.md` and update `<change-notes>` in `src/main/resources/META-INF/plugin.xml`.
3. Run `./gradlew check buildPlugin verifyPlugin` locally.
4. Push to `main` and wait for the `Build` workflow to finish creating/updating the draft release.
5. Review and publish the GitHub Release — `release.yml` will automatically sign and upload the plugin to JetBrains Marketplace.
