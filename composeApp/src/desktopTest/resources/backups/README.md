# Released v1 backups

These are unedited UTF-8 backup files from the original desktop JARs extracted from the published Windows installers. The data is fictional. A headless JVM seeded each release's own Room database and read the same DAOs as Settings' export/backup actions (`getAll`, `getByEntryId` in `orderIndex` order, `getAllTags`). The release's `ExportController.createBackup` wrote the files. The bytes were also checked against that release's `convertToExportData` → `exportToJson`, the serialization path used by manual export. No Windows UI, picker, or real account or library was used.

| Fixture | Release and source commit | Fixture SHA-256 |
| --- | --- | --- |
| `beta-library.json` | [`beta` (0.2.0)](https://github.com/AniBeaver/AniBeaver/releases/tag/beta), `4ac0537908d02f154c6ddc12b7198beb58946cdf` | `7106b39f1b6977b7d3fde8c351afffd9cd9f9172d17a865003f61ef3fadd42db` |
| `beta2-library.json` | [`beta2` (0.3.0)](https://github.com/AniBeaver/AniBeaver/releases/tag/beta2), `71bd942bba40832f9f876facd765fa9057ed0659` | `898f670e94088481188874422282e459b49677fb978f546f31e2879596b1e715` |

Both files are version 1 and contain one anime, one manga, five tag records and three ordered references. Deleting tags in the historical database leaves stale IDs in the stored entry lists that the export copies. `beta` exports custom tag memberships and type `CUSTOM`; those surviving labels and memberships become genres on restore. `beta2` omits the `customTagIds` field entirely. Its seed has a junction-only `(42, 7)` membership; the backup includes both IDs, but not the link. Restore cannot infer that link, or any row or membership a legacy release omitted. The fake foreign artwork paths likewise hold no image bytes; keep the original managed `images` folder, or reattach a local cover/banner from an independent copy. Remote URLs are retained for later re-download, not fetched by the restore.

Installer SHA-256:

- `AniBeaver-0.2.0-installer.exe`: `9afc2d29940b24a4c447baf53751ec4e07cec428a31f248e0d17fc168e684085`
- `AniBeaver-0.3.0.exe`: `bde90702b8da5e7bdadb717c99724f95936cfb9b128ee7f1ebc5b4efef4cb6b3`
