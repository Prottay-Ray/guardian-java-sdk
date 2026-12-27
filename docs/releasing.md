# Releasing

This page is for the owner. It says how a version of the SDK gets to Maven Central. Nothing in this repository publishes anything by itself: the workflow uploads a signed bundle, and it stays invisible until you publish it by hand.

**A version on Maven Central stays there forever.** It cannot be changed or deleted, only replaced by a newer one.

## Before the first release

Do this once.

### 1. The account

1. Open [central.sonatype.com](https://central.sonatype.com) and sign in **with GitHub** as `Prottay-Ray`.
2. Look at [Namespaces](https://central.sonatype.com/publishing/namespaces). `io.github.prottay-ray` or a similar name is usually there and verified, because it comes from your GitHub name.
3. **Compare it with the group of this SDK, `io.github.prottay-ray`.** Maven Central accepts only a group that belongs to a verified namespace. If they differ, change the group first, as [below](#the-group).

### 2. The signing key

Maven Central wants every file signed. Create the key on your own computer:

```bash
gpg --quick-generate-key "guardian-java-sdk releases <your address>" rsa4096 sign 3y
```

- **Create a new key with only one address, and one that may be public.** Do not use a key that you already have. A key shows every address that was ever added to it, also those that you revoked, so it can make a private address or the one of your work public. Nobody can remove it from the key servers again.
- Choose a long password, and keep it in your password manager.
- Use this command as it is. It creates a key without subkeys, because Maven Central cannot check signatures of subkeys.

Find its fingerprint, and send the public part to a key server that Maven Central asks:

```bash
gpg --list-secret-keys --keyid-format=long
```

```bash
gpg --keyserver keyserver.ubuntu.com --send-keys <fingerprint>
```

Keep a copy of the private key and of the revocation certificate that `gpg` created somewhere safe and offline. Whoever has the key and its password can sign as you.

### 3. The token

At [central.sonatype.com/usertoken](https://central.sonatype.com/usertoken), generate a user token and choose when it ends. It has two parts, a username and a password. The page shows them only once.

### 4. GitHub

The secrets belong to an environment, so that only the workflow for releases can read them.

1. In the settings of the repository, create the environment `maven-central`.
2. Below "Deployment branches and tags", allow only tags with the pattern `v*`.
3. Below "Required reviewers", add yourself. GitHub then asks you before the secrets are used. For a private repository, this depends on your plan. Without it, everybody who may start workflows and create tags can use the secrets.
4. Add these secrets to the environment, not to the repository:

| Secret | Value |
|---|---|
| `GUARDIAN_SIGNING_KEY` | The private key as text, from `gpg --armor --export-secret-keys <fingerprint>` |
| `GUARDIAN_SIGNING_PASSWORD` | Its password |
| `CENTRAL_USERNAME` | The first part of the token |
| `CENTRAL_PASSWORD` | The second part of the token |

5. Below "Rules", add a rule for tags `v*` that forbids to change and delete them.

The project on Maven Central links to this repository and its licence, so make the repository public before the first release.

## The version

Versions follow [Semantic Versioning](https://semver.org). [Decision 37](decisions.md#37-what-stays-the-same-in-1x) says what counts as a change that breaks something. Server, console and SDK have the same number, so release all three together, the server first: a new SDK can need something that only the new server has.

## Every release

1. Make sure that CI and the workflow "Vulnerabilities" are green for the newest commit on `main`.
2. In `CHANGELOG.md`, rename `[Unreleased]` to the version and the date, such as `## [1.0.0] - 2027-01-31`, and add an empty `[Unreleased]` above. Set the version in the examples of `README.md` and `docs/testing.md`. For 1.0.0, also remove what README and `SECURITY.md` say about not being published. Commit and push it, and wait for CI.
3. Tag this commit, signed with your key. The number after `v` becomes the version:

   ```bash
   git tag -s v1.0.0 -m "Version 1.0.0"
   ```

   ```bash
   git push origin v1.0.0
   ```

4. On GitHub, open Actions, Release, "Run workflow", and choose the **tag** below "Use workflow from". Or:

   ```bash
   gh workflow run release.yml --ref v1.0.0
   ```

5. The first job runs all tests, and the second one creates the bundle, both without any secret. Then GitHub asks you to approve the third one, which signs, uploads, and waits until Maven Central has checked the bundle. It fails with the reasons when something is missing.
6. At [Deployments](https://central.sonatype.com/publishing/deployments), look at the files. **Publish** makes them public, and there is no way back. **Drop** removes them, and you can start again with the same number.
7. Create a release on GitHub from the tag, with the text of the changelog.
8. When the next version is not a patch, set it in `gradle.properties`, such as `1.1.0-SNAPSHOT`.

When something is wrong with a version that is already public, release a new one and say in the changelog what was wrong with the old one.

## Checking the result

It takes a while until the files are at `https://repo1.maven.org/maven2/io/github/prottay-ray/`, and longer until the search finds them. Then check:

- An empty application with `io.github.prottay-ray:guardian-spring-boot-starter:1.0.0` and only `mavenCentral()` as its repository starts, and stops with the message that `guardian.server-url` is missing.
- The signature is good. Download a jar and its `.asc`, and run `gpg --verify <file>.asc <file>`.
- The page of each of the three modules shows the licence, the link to this repository, and the right libraries.

## Trying it without publishing

This creates the same bundle on your computer and uploads nothing. The changelog needs a section for the version:

```bash
./gradlew centralBundle -Pversion=1.0.0
```

Then sign it. The script needs `gpg`, `zip` and `unzip`:

```bash
export GUARDIAN_SIGNING_KEY="$(gpg --armor --export-secret-keys <fingerprint>)"
```

```bash
read -rs GUARDIAN_SIGNING_PASSWORD && export GUARDIAN_SIGNING_PASSWORD
```

```bash
.github/scripts/sign-bundle.sh build/central/guardian-java-sdk-1.0.0-unsigned.zip build/central/guardian-java-sdk-1.0.0.zip
```

The result is `build/central/guardian-java-sdk-1.0.0.zip`. Each of the three modules has its jar, sources, Javadoc, POM, Gradle metadata, and a list of all libraries in it (`-cyclonedx.json`, an SBOM in the format CycloneDX). Each of these files has a signature and checksums.

## The group

The group in `build.gradle.kts` is `io.github.prottay-ray`, because Maven Central gives you the namespace of your GitHub name, and it cannot change after the first release, because a new group is a new library for everybody who uses it.
