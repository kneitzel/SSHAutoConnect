# Recognize a server and choose credential storage

[Create, migrate and recover profiles](../profiles/README.md) · [Handbook](../README.md) · [Connect, inspect mappings and resume setup](../connections/README.md)

## Procedure
<!-- doc: id=identity.use kind=task audience=user,developer -->
<!-- relates: IDENTITY-01 IDENTITY-02 IDENTITY-03 IDENTITY-04 -->

Before the first **Connect**, obtain the expected server fingerprint through an independent trusted channel. Confirm only a match. Treat a changed key as a separate investigation. A password authenticates a login while a passphrase opens a private key. Use session-only entry unless encrypted storage is needed.

After moving to another machine, verify the host again and supply credentials in the new session. Check the original workstation and key store before explicitly replacing credentials that cannot be decrypted.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| IDENTITY-01 | Decline a previously unknown SSH host in a fresh fixture. | The connection fails without creating a trust file. |
| IDENTITY-02 | Present a different key at a previously accepted endpoint. | Connection fails without offering ordinary first-use acceptance. |
| IDENTITY-03 | Protect the same credentials twice and attempt decryption under a different target ID. | The nonces differ. The wrong target cannot decrypt the saved envelope. |
| IDENTITY-04 | Lose the existing key and try to replace an encrypted envelope silently. | The operation fails without creating a replacement key. |

## Implementation
<!-- doc: id=identity.design kind=implementation audience=developer -->
<!-- relates: IDENTITY-01 IDENTITY-02 IDENTITY-03 IDENTITY-04 -->

[VerifiedHostKeys 51-98](../../src/main/java/de/kneitzel/runtime/VerifiedHostKeys.java#L51-L98) reloads the known-host file inside a lock. A new accepted key is appended. A known host with an unexpected key follows the changed-key path. [CredentialProtection 41-111](../../src/main/java/de/kneitzel/security/CredentialProtection.java#L41-L111) binds stored data to target identity. [NativeKeyStore](../../src/main/java/de/kneitzel/security/NativeKeyStore.java) handles system key storage and [SSHAutoConnect 1111-1170](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L1111-L1170) selects and recovers session credentials. External terminal clients apply their own trust policy.

## Operations
<!-- doc: id=identity.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: IDENTITY-01 IDENTITY-02 IDENTITY-03 IDENTITY-04 -->

A changed-key warning can indicate a rebuilt server or an unexpected endpoint. Stop and compare the host, port and independently confirmed key. Keep the current trust record during investigation. If the key store is unavailable, use session-only input and retain existing encrypted data. The optional [native store test](../../src/test/java/de/kneitzel/NativeKeyStoreTest.java#L25) is separate from tests with a simulated store.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| IDENTITY-01 | [VerifiedHostKeys 51-98](../../src/main/java/de/kneitzel/runtime/VerifiedHostKeys.java#L51-L98) | [SshIntegrationTest 248-251](../../src/test/java/de/kneitzel/SshIntegrationTest.java#L248-L251) · Complete |
| IDENTITY-02 | [VerifiedHostKeys 60-76](../../src/main/java/de/kneitzel/runtime/VerifiedHostKeys.java#L60-L76) | [SshIntegrationTest 259-284](../../src/test/java/de/kneitzel/SshIntegrationTest.java#L259-L284) · Complete |
| IDENTITY-03 | [CredentialProtection 41-111](../../src/main/java/de/kneitzel/security/CredentialProtection.java#L41-L111) | [CredentialProtectionTest 54-71](../../src/test/java/de/kneitzel/CredentialProtectionTest.java#L54-L71) · Complete |
| IDENTITY-04 | [CredentialProtection 41-82](../../src/main/java/de/kneitzel/security/CredentialProtection.java#L41-L82) | [CredentialProtectionTest 80-88](../../src/test/java/de/kneitzel/CredentialProtectionTest.java#L80-L88) · Complete |

[Return to the handbook](../README.md)
