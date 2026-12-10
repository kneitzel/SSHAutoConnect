# SSHAutoConnect

- **Build and verification.** Use the [README build entry point](README.md) from
  this checkout. `scripts/Build.java` prepares the pinned NeitzelLib snapshot in
  the isolated Maven cache. Use a display for desktop tests and `xvfb-run` on
  headless Linux.
- **SSH setup, retry or disconnect.** Follow the
  [SSH lifecycle code path](README.md#ssh-connection-lifecycle) to the
  coordinator, transport and lifecycle tests.
- **Stored settings, defaults or migration.** Follow the
  [configuration code path](README.md#configuration-and-migration) to the model,
  validation, persistence and compatibility tests.
- **File listings, transfers or cancellation.** Follow the
  [SFTP code path](README.md#sftp-transfers) to the view, connection queue,
  staging and integration tests.
- **Documentation impact.** Review the [PR template](.github/pull_request_template.md)
  before handing off a change. Update affected user guidance, code map entries
  and Javadoc with the implementation. Identify the changed documentation and
  its verification, or explain which relevant contract still holds.
