# Documentation development

Use Node.js 22. Run `npm ci --prefix docs`, then `npm run dev --prefix docs`.
Run `npm run build --prefix docs` before submitting a change.

GitHub Actions builds pull requests and deploys changes from main. In Settings → Pages, set the source to GitHub Actions and the custom domain to `ksignal.alimmz.dev`. In DNS, set a CNAME for `ksignal` pointing to `alimmzdev.github.io`. Enable HTTPS in Pages after GitHub verifies DNS and issues the certificate. The workflow builds URLs for the root of the custom domain.

## Document a version

For each version, update the table in the root README and add a section to [Versions](./versions) with the source revision, minimum API version, example and upgrade notes. Label new examples in the guides and sample with their first supported version. Keep the install snippets on the latest version listed in [Maven Central metadata](https://repo.maven.apache.org/maven2/dev/alimmz/ksignal/maven-metadata.xml). After publication, update both the README and Getting Started and verify their links.
