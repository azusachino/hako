# Security policy

## Report a vulnerability privately

Use GitHub's private vulnerability reporting on
[azusachino/hako](https://github.com/azusachino/hako/security/advisories/new): open the
repository's **Security** tab and choose **Report a vulnerability**. The report stays
private until an advisory is published, so the details never have to go into a public
issue.

Please describe the affected version, the device and Android version, what an attacker
gains, and the steps to reproduce. Do not include a real tracker token; a placeholder
shows the problem just as well.

## Scope

hako stores each tracker's access token on the device, in an app-private directory
that is excluded from Android backup; the rules and the reason are in
[docs/spec.md](docs/spec.md) and `TokenStore`. Handling is therefore in scope:

- a token written somewhere the backup rules do not exclude, sent to a host the
  tracker does not own, or left behind after signing out;
- a token in a log, a crash report or an exported file;
- a way for another app on the device to read the token files.

## Supported versions

This is a pre-release app. Only the latest release receives fixes.
