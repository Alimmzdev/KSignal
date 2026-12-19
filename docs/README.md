# Documentation development

Use Node.js 22. Run `npm ci --prefix docs`, then `npm run dev --prefix docs`.
Run `npm run build --prefix docs` before submitting a change.

GitHub Actions builds pull requests and deploys changes from main. In Settings → Pages, set the source to GitHub Actions and the custom domain to `ksignal.alimmz.dev`. In DNS, set a CNAME for `ksignal` pointing to `alimmzdev.github.io`. Enable HTTPS in Pages after GitHub verifies DNS and issues the certificate. The workflow builds URLs for the root of the custom domain.

## Planned domain migration

Keep the current site active until `signalr-klient.alimmz.dev` is configured. Verify domain ownership in GitHub Pages, create the DNS-only CNAME `signalr-klient` pointing to `alimmzdev.github.io`, then switch the Pages custom domain and `docs/public/CNAME` together. Check HTTPS and update the README link. Redirect old documentation paths at the DNS provider’s HTTP edge and remove any unused Pages alias.

## Document a version

For each version, update the table in the root README and add a section to [Versions](./versions) with the source revision, minimum API version, example and upgrade notes. Label new examples in the guides and sample with their first supported version. Keep the quickstart on the published 0.x coordinates until the new artifact appears in Maven Central. After publication, update both the README and Getting Started and verify their links.
