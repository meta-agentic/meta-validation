# Contributing to meta-validation

Thank you for helping. This page says how a change gets in.

## Before you start

- For a bug, open an issue with the smallest annotated type that shows it, the command you ran and what you expected.
- For a new feature, open an issue first, so we can agree on the shape before you write it.
- For a security problem, do not open an issue: follow the [security policy](https://github.com/meta-agentic/.github/blob/main/SECURITY.md).

## Building

You need Java 17 or later and Maven.

```sh
mvn verify                                                   # build and test
mvn install && mvn -f samples/lending-library/pom.xml verify # the sample project, as a user would build it
scripts/check-license-headers.sh                             # every file names its licence
```

Turn on the local hooks once per clone, so a commit is checked before it leaves your machine:

```sh
git config core.hooksPath .githooks
```

## A pull request

- One change per pull request, with tests for what it changes. A rule the processor applies has a test with one input that shows it.
- Every new file starts with `SPDX-License-Identifier: Apache-2.0`.
- Examples, fixtures and tests use the lending library of the README: books, loans, members.
- Commit messages and pull-request texts say what changed and why, in plain words. They carry no ticket numbers from other trackers: CI refuses text that looks like one. Reference an issue of this repository as `#123`.
- The first time you open a pull request, a bot asks you to sign the [contributor licence agreement](CLA.md). Sign once by replying with the sentence it gives you.

## Licence

By contributing you agree that your contribution is licensed under the [Apache License 2.0](LICENSE), as the agreement says.
