# Administrator workflow — incremental implementation

1. Select the deployed environment and authenticate with the existing access key (demo mode works without WCC or Oracle).
2. In Application settings, use the configured source WCC storage rule. The demo defaults to `FileSystemRule`.
3. In Create Migration Job, enter the job name and inclusive original creation date range, then click **Get Eligible Records**. This creates an unassigned draft and discovers actual eligible WCC revisions in WCC mode, or simulated revisions in demo mode.
4. Once discovery is READY and non-empty, select **Standard**, **Infrequent Access**, or **Archive**. All three are available in demo mode. Live WCC only allows the previously configured and supported Standard and Infrequent Access mappings; Archive is visible but disabled.
5. Click **Start Migration** and confirm the count and tier. The server assigns the approved tier's WCC storage rule to the existing manifest and starts in one transaction; an invalid or stale selection cannot launch work. The existing live-write, overlap and environment safeguards remain enabled.
6. Review the selected job in **Migration Status**. Refresh manually or wait for automatic polling. The overview dashboard is still historical, not limited to the selected job.

Changing name, range or source rule invalidates the displayed approval; discover again. A saved unassigned draft can be opened in Migration Status and resumed with **Continue tier selection**. A failed or empty discovery cannot start. The same READY unassigned draft may be rediscovered; no second WCC scan is needed just to change the tier.

The utility stores a reserved non-writable target marker until the administrator selects a destination (no table changes needed). Drafts and their discovered revision entries remain in job history. Existing direct rule-pair API workflows remain supported.

Configure MIG_TIER_STANDARD and MIG_TIER_INFREQUENTACCESS with distinct approved WCC storage rules (Spring property mig.tier.standard / mig.tier.infrequentaccess). The selected rule is persisted with the job; the existing WCC adapter checks object storage metadata against the configured rule-to-tier mapping. Confirm mappings against actual WCC and OCI before enabling writes. Live Archive is not enabled by this change.

Remaining: persistent database-managed users and connection settings, database activation and Create Tables, centralized environment selection, and live integration validation. Each backend remains bound to its own environment and schema. No live writes are authorized by this change.
