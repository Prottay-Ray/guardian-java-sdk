# Releasing

This page is for the owner. It says how a version of the SDK gets to Maven Central. Nothing in this repository publishes anything at Maven Central by itself: a tag such as `v1.0.0` uploads a signed bundle, and it stays invisible until you publish it by hand. [Releasing Guardian](https://github.com/Prottay-Ray/guardian/blob/main/docs/releasing.md) says how all four repositories are released together.

**A version on Maven Central stays there forever.** It cannot be changed or deleted, only replaced by a newer one.

## Before the first release

Do this once.

1. **Choose the address.** Maven Central takes over the primary address of your GitHub account, so that one must be allowed to become public. Look at it in [the settings of GitHub](https://github.com/settings/emails) first.
2. **Create the account.** Sign in to [central.sonatype.com](https://central.sonatype.com) **with GitHub** as `Prottay-Ray`. [Namespaces](https://central.sonatype.com/publishing/namespaces) then shows `io.github.prottay-ray` as verified. [The group](#the-group) of this SDK has to belong to it.
3. **Create a token** at [central.sonatype.com/usertoken](https://central.sonatype.com/usertoken), and choose when it ends. The page shows its username and its password only once.
4. **Start the script** in a terminal. It needs `gh`, signed in as `Prottay-Ray`, and `gpg`, `curl`, `zip` and `unzip`:

   ```bash
   .github/scripts/set-up-maven-central.sh <your address>
   ```

   The address becomes part of the signing key, which everybody can see, and nobody can remove it from the key server again. So it must be one that may be public.
5. **Copy the folder `~/.gnupg-guardian`** to a place that is safe and offline. It has the key and the certificate that revokes it. Keep its password in your password manager. Whoever has both can sign as you.

The script can run again at any time. It does this:

- It creates the environment `maven-central` on GitHub, which only tags `v*` can use.
- It asks for the token, and checks it at Maven Central.
- It creates a signing key in a folder of its own, away from your other keys. A key shows every address that was ever added to it, so this one has only the address that you choose.
- It gives the token, the key and its password to the environment as secrets. None of them gets onto the screen or into a list of processes.
- It asks before it sends the public part of the key to the key server, where Maven Central looks for it.

Leave "Required reviewers" of the environment empty. The upload waits for you at Maven Central, and a reviewer would have to agree twice in every release. The project on Maven Central links to this repository and its licence, so the repository has to stay public.

### Who can release

Only the owner. GitHub enforces it:

- Nobody else can write to this repository, and a rule lets only the owner create a tag `v*`.
- Only the workflow of such a tag can read the secrets.
- Another rule forbids to change or delete such a tag, for the owner too.

The release also refuses a commit that is not on `main`. [The script of guardian](https://github.com/Prottay-Ray/guardian/blob/main/docs/releasing.md#1-set-up-the-repositories) sets both rules. Whoever may push a tag `v*` can use the secrets, so keep these rules when you let somebody else write here.

### Renewing the token and the key

Nobody reminds you, so put both dates into your calendar.

**The token** ends when you chose. Create a new one on the same page, and give it to GitHub:

```bash
.github/scripts/set-up-maven-central.sh --token
```

**The key** ends after three years. In the last 90 days, or after its end, this makes it good for three more:

```bash
.github/scripts/set-up-maven-central.sh --key <the same address>
```

Type `yes` when it asks whether to publish the key, because Maven Central has to see the new date. It stays the same key, so old signatures stay good. Then copy the folder again. On another computer, put the copy back to `~/.gnupg-guardian` first, or the script creates a new key.

## The version

Versions follow [Semantic Versioning](https://semver.org). [Decision 37](decisions.md#37-what-stays-the-same-in-1x) says what counts as a change that breaks something. Server, console and SDK have the same number, so release all three together, the server first: a new SDK can need something that only the new server has.

## Every release

1. Make sure that CI and the workflow "Vulnerabilities" are green for the newest commit on `main`.
2. In `CHANGELOG.md`, rename `[Unreleased]` to the version and the date, such as `## [1.0.0] - 2027-01-31`, and add an empty `[Unreleased]` above. Set the version in the examples of `README.md` here, and of `docs/start/first-service.md` and `docs/java-sdk/testing.md` in guardian. For 1.0.0, also remove what README and `SECURITY.md` say about not being published, and link to the changelog in the README again. Commit and push it, and wait for CI.
3. See whether the release would accept it. This prints its text, or says what is missing:

   ```bash
   python3 .github/release_notes.py v1.0.0
   ```

4. Tag this commit, signed with your key. **This starts the release.** The number after `v` becomes the version:

   ```bash
   git tag -s v1.0.0 -m "Version 1.0.0" && git push origin v1.0.0
   ```

5. The workflow "Release" checks the tag and the secrets first, and says within a minute when one is missing. Then it runs all checks and creates the bundle, both without any secret. Then it publishes [a proof](#checking-the-result) that it built these files. In the end it signs and uploads the bundle, waits until Maven Central has checked it, and creates the release on GitHub.
6. At [Deployments](https://central.sonatype.com/publishing/deployments), look at the files. **Publish** makes them public, and there is no way back. **Drop** removes them.
7. When the next version is not a patch, set it in `gradle.properties`, such as `1.1.0-SNAPSHOT`.

### When a release fails

- **A secret is missing or wrong, or Maven Central did not answer:** correct it with [the script](#renewing-the-token-and-the-key), and choose **Re-run failed jobs** in the run. When the log of the upload already says "Uploaded as deployment", look at [Deployments](https://central.sonatype.com/publishing/deployments) first. Drop that one before you start the job again, or there are two.
- **A check fails, or Maven Central found problems in the files:** nothing is public. Drop the deployment if there is one, correct it on `main`, and use the next number, because a tag cannot move.

When something is wrong with a version that is already public, release a new one and say in the changelog what was wrong with the old one.

## Checking the result

It takes a while until the files are at `https://repo1.maven.org/maven2/io/github/prottay-ray/`, and longer until the search finds them. Then check:

- An empty application with `io.github.prottay-ray:guardian-spring-boot-starter:1.0.0` and only `mavenCentral()` as its repository starts, and stops with the message that `guardian.server-url` is missing.
- The signature is good. Download a jar and its `.asc`, and run `gpg --verify <file>.asc <file>`.
- This workflow built the file. The signature only says that your key signed it:

  ```bash
  gh attestation verify <file>.jar --repo Prottay-Ray/guardian-java-sdk
  ```

- The page of each of the three modules shows the licence, the link to this repository, and the right libraries.

## Trying a candidate

A tag such as `v1.0.0-rc.1` runs all checks and creates the bundle, but uses no secret and uploads nothing to Maven Central. Its files get [the same proof](#checking-the-result) as those of a release, which is public and stays. The changelog can still say `[Unreleased]`. When the run has finished, get its bundle, which is there for 30 days:

```bash
gh run download --repo Prottay-Ray/guardian-java-sdk --name bundle <number of the run>
```

```bash
unzip guardian-java-sdk-1.0.0-rc.1-unsigned.zip -d guardian-candidate
```

The folder is a repository for Gradle and Maven. Name it in an application, with its whole path. For Gradle, in `build.gradle.kts`:

```kotlin
repositories {
    maven { url = uri("/path/to/guardian-candidate") }
    mavenCentral()
}

dependencies {
    implementation("io.github.prottay-ray:guardian-spring-boot-starter:1.0.0-rc.1")
}
```

For Maven, in `pom.xml`:

```xml
<repositories>
    <repository>
        <id>guardian-candidate</id>
        <url>file:///path/to/guardian-candidate</url>
    </repository>
</repositories>
```

## Trying it without publishing

This creates the same bundle on your computer and uploads nothing. Unless it is a candidate, the changelog needs a section for the version:

```bash
./gradlew centralBundle -Pversion=1.0.0
```

Then sign it. The script needs `gpg`, `zip` and `unzip`:

```bash
export GUARDIAN_SIGNING_KEY="$(gpg --homedir ~/.gnupg-guardian --armor --export-secret-keys)"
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
