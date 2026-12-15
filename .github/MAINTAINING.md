# Protecting main

Import [main-ruleset.json](main-ruleset.json) under Settings → Rules → Rulesets → New ruleset → Import a ruleset, then save it as Active. The ruleset targets main and requires a pull request, passing Linux and macOS CI checks, and resolved review conversations. It blocks force pushes and deletion. Feature branches remain available for contributors and maintainers.

The minimum approval count is zero so a sole maintainer can merge their own pull requests after CI passes. Review external contributions before merging. Once a second maintainer is available, consider requiring one approval. If you rename a CI job, update the required check in the active ruleset and in the JSON.
