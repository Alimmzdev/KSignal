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

For each version, update the table in the root README and add a section to [Versions](./versions) with the source revision, minimum API version, example and upgrade notes. Label new examples in the guides and sample with their first supported version. Keep the quickstart on the published 0.x coordinates until the new artifact appears in Maven Central. After publication, update both the README and Getting Started and verify their links.
