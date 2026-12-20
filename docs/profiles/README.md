# Create, migrate and recover profiles

[Handbook](../README.md) · [Recognize a server and choose credential storage](../identity/README.md)

## Procedure
<!-- doc: id=profiles.use kind=task audience=user,developer -->
<!-- relates: PROFILE-01 PROFILE-02 PROFILE-03 PROFILE-04 PROFILE-05 -->

Use **Profile → New profile**. Choose a recognizable name and enable SSH for terminals, mappings, SFTP or VNC. A direct RDP or IP-KVM profile can omit SSH. Save, reopen the editor and confirm the endpoints. Cancel an unfinished edit before switching profiles. Changes to live settings take effect on a new session.

For a legacy installation check the [platform paths](../user-guide.md#authentication-and-storage) first. If only `~/.sshAutoConnect-configs.json` exists, correct invalid entries or explicitly exclude them before **Application → Accept migration**. Verify the proposed command assignments, particularly Stop commands that remain available without new automatic actions.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| PROFILE-01 | Load a version-one document and save it successfully. | Load upgrades in memory and leaves the original bytes alone. Save writes the current schema. |
| PROFILE-02 | Read a legacy record containing start and stop commands. | Review retains both command names and a single start assignment. The original is unchanged and the new JSON excludes the plaintext password. |
| PROFILE-03 | Load malformed JSON, then try saving through the same repository. | Load and save both fail and the malformed bytes remain intact. |
| PROFILE-04 | Fail the final replacement of a valid configuration. | The previous document survives and the temporary file is removed. |
| PROFILE-05 | Try duplicate profile names, an unknown assigned command and duplicate local mapping ports separately. | Validation rejects each candidate before persistence. |

## Implementation
<!-- doc: id=profiles.design kind=implementation audience=developer -->
<!-- relates: PROFILE-01 PROFILE-02 PROFILE-03 PROFILE-04 PROFILE-05 -->

[AppConfig 15-40](../../src/main/java/de/kneitzel/model/AppConfig.java#L15-L40) declares schema 4 and application defaults. [LegacyMigration 37-118](../../src/main/java/de/kneitzel/config/LegacyMigration.java#L37-L118) builds a proposal with separate session credentials. [ConfigurationRepository 55-84](../../src/main/java/de/kneitzel/config/ConfigurationRepository.java#L55-L84) validates schema and IDs, restores compatible keyboard defaults and selects system X11 for versions 1 and 2. [Configurations 61-126](../../src/main/java/de/kneitzel/config/Configurations.java#L61-L126) checks cross-record constraints. A save writes, forces and atomically replaces from a sibling temporary file.

## Operations
<!-- doc: id=profiles.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: PROFILE-01 PROFILE-02 PROFILE-03 PROFILE-04 PROFILE-05 -->

Quit before preparing an offline copy of `config.json`. Protect legacy files because they can still contain plaintext secrets. Never rely on a JSON copy to transfer the operating system key.

Use these validation checks when reviewing a failed save.

| Setting | Accepted values and dependencies |
| --- | --- |
| Profile | A unique name, at most one SSH target and at least one target or endpoint. A VNC endpoint refers to that profile's SSH target. |
| Application | Cleanup time 1–3600 seconds. At least one local location. Parallel transfers 1–16. |
| SSH target | Host and user are required. Named commands have distinct names and 1–3600 second timeouts. Avoid duplicate local mapping ports within one target. |
| Reference | Each assignment names an existing command on that target and uses a matching target or mapping event. Each selected keyboard rule set must exist. |

For a load failure preserve the original bytes, check schema, duplicate IDs and stale references, repair a copy or restore the last known good file, then restart. For a failed save check directory permissions, free space and atomic replacement support.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| PROFILE-01 | [ConfigurationRepository 55-81](../../src/main/java/de/kneitzel/config/ConfigurationRepository.java#L55-L81) | [RepositoryTest 73-112](../../src/test/java/de/kneitzel/RepositoryTest.java#L73-L112) · Complete |
| PROFILE-02 | [LegacyMigration 37-118](../../src/main/java/de/kneitzel/config/LegacyMigration.java#L37-L118) | [RepositoryTest 504-525](../../src/test/java/de/kneitzel/RepositoryTest.java#L504-L525) · Complete |
| PROFILE-03 | [ConfigurationRepository 136-140](../../src/main/java/de/kneitzel/config/ConfigurationRepository.java#L136-L140) | [RepositoryTest 392-399](../../src/test/java/de/kneitzel/RepositoryTest.java#L392-L399) · Complete |
| PROFILE-04 | [ConfigurationRepository 136-171](../../src/main/java/de/kneitzel/config/ConfigurationRepository.java#L136-L171) | [RepositoryTest 439-454](../../src/test/java/de/kneitzel/RepositoryTest.java#L439-L454) · Complete |
| PROFILE-05 | [Configurations 61-234](../../src/main/java/de/kneitzel/config/Configurations.java#L61-L234) | [RepositoryTest 459-472](../../src/test/java/de/kneitzel/RepositoryTest.java#L459-L472) · Complete |

[Return to the handbook](../README.md)
