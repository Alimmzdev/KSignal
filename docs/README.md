# Documentation development

Use Node.js 22. Run `npm ci --prefix docs`, then `npm run dev --prefix docs`.
Run `npm run build --prefix docs` before submitting a change.

## Documentation domain

GitHub Actions builds pull requests and deploys from main. The site uses the root of `signalr-klient.alimmz.dev`. The Pages workflow requires the custom domain to be configured separately in GitHub.

1. Verify ownership of `alimmz.dev` in GitHub Pages. Keep the old site available while preparing the change.
2. Create a DNS-only CNAME for `signalr-klient` pointing to `alimmzdev.github.io`. Check with `nslookup -type=CNAME signalr-klient.alimmz.dev`.
3. Select GitHub Actions in Settings → Pages, save the new custom domain, wait for the DNS check and certificate, then enforce HTTPS.
4. Verify the home page and `/getting-started.html` over HTTPS before switching public links. Update the repository homepage. Configure an HTTPS redirect from `ksignal.alimmz.dev` that preserves paths and query strings, or remove the unused DNS alias.

## Document a version

For each version, update the table in the root README and add a section to [Versions](./versions) with the source revision, minimum API version, example and upgrade notes. Label new examples in the guides and sample with their first supported version. Verify the published version on Maven Central before updating the Gradle snippets, imports and links in the README, site navigation, Getting Started, Platform Setup and migration guide.

## API reference

Run `./gradlew :signalr-klient:dokkaGeneratePublicationHtml` with JDK 21 and Android SDK 35. Open `signalr-klient/build/dokka/html/index.html` to inspect the generated API. Keep KDoc next to the public declarations in commonMain. The Documentation workflow copies the generated HTML into `/api/` after VitePress builds and publishes both sites together from main.
