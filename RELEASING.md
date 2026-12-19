# Releasing SignalR Klient

The release workflow stages a signed Kotlin Multiplatform publication under `dev.alimmz:signalr-klient`. Normal builds default to a local snapshot. Push a stable tag such as `v1.0.0` or a numbered release candidate such as `v1.0.0-RC1` on a commit reachable from main to start staging. The workflow strips the leading `v` and preserves the uppercase `-RC1` suffix. Both require manual approval in Central Portal.

## One-time setup

1. Verify `dev.alimmz` in [Central Portal](https://central.sonatype.com/publishing/namespaces). Open [User Tokens](https://central.sonatype.com/usertoken), select **Generate User Token**, then choose a display name and expiration date. Save both generated fields in a password manager.
2. Use a dedicated, passphrase-protected OpenPGP signing key. On a trusted computer with GnuPG, run the following commands. Replace the example identity with a public maintainer identity. Enter a strong passphrase at the prompt and keep a secure backup of the key and revocation certificate.

   ```sh
   gpg --quick-generate-key "Your Name <public@example.org>" rsa4096 sign 2y
   gpg --list-secret-keys --fingerprint
   ```

3. Set `FPR` to the full fingerprint of the new signing key. Upload only the public key to a keyserver and confirm it can be found.

   ```sh
   FPR=YOUR_FULL_FINGERPRINT
   gpg --keyserver hkps://keyserver.ubuntu.com --send-keys "$FPR"
   ```

4. Create a [GitHub environment](https://github.com/Alimmzdev/SignalR-Klient/settings/environments) named `maven-central`. Restrict deployments to release tags matching `v*.*.*`. Configure reviewer approval where available. Add these environment secrets.

   | Secret | Value |
   | --- | --- |
   | `MAVEN_CENTRAL_USERNAME` | Username generated with the Central Portal token |
   | `MAVEN_CENTRAL_PASSWORD` | Password generated with that token |
   | `SIGNING_KEY` | Entire ASCII-armored private key including both delimiter lines |
   | `SIGNING_PASSWORD` | Signing key passphrase |

   To set the private key directly using authenticated GitHub CLI, run this pipeline in Bash on the trusted computer. Never paste a private key into a chat, issue or repository.

   ```bash
   set -o pipefail
   gpg --armor --export-secret-keys "$FPR" | gh secret set SIGNING_KEY --repo Alimmzdev/SignalR-Klient --env maven-central
   ```

## Stage and publish

Before tagging, move the relevant [Unreleased](CHANGELOG.md#unreleased) entries under the new version and UTC release date. Link the version to its GitHub Release and update the Unreleased comparison to start at the new tag.

Review the main branch, confirm CI passes, update the README for the planned version and check that Central has no existing release for those coordinates. From a clean, current checkout of main, use an unused version.

```sh
git tag -a v1.0.0 -m "SignalR Klient 1.0.0"
git push origin v1.0.0
```

Watch [Actions](https://github.com/Alimmzdev/SignalR-Klient/actions/workflows/release.yml). Review the validated deployment in [Central Portal](https://central.sonatype.com/publishing/deployments). Check version, signatures and all seven modules including the root publication. Click Publish only when ready. Published versions are immutable. Drop an incorrect staging deployment before retrying.

## Klibs.io indexing

After staging succeeds, the separate `notify-klibs` job sends only the root Maven coordinates to the [JetBrains notifier endpoint](https://github.com/JetBrains/klibs-io/tree/master/notifier-plugin). Open the status link in the Actions summary. Approve the deployment in Central Portal within four days of notification. Klibs.io still needs the exact version on Google's Maven Central mirror, including the Kotlin tooling metadata and a POM pointing to the public GitHub repository.

If notification fails or expires, rerun only the notification job after publication. Do not stage the same release again. If the artifact is present on the mirror but remains missing after discovery, follow the [Klibs.io indexing instructions](https://klibs.io/faq#how-do-i-add-a-project).
