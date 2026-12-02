# AKKPS Post-Login UI Evidence Inventory

This inventory records only UI structures visible in repository reference screenshots under `akkps-screens/`. It is not a live-account validation and does not prove that a role can submit, edit, export, or download data.

## Evidence reviewed

- Reference set: `akkps-screens/Screenshot 2026-11-17 at ... TerraMark.png`
- AWD edit set: `akkps-screens/Screenshot 2026-11-26 at ... TerraMark.png`
- No passwords, OTPs, full Aadhaar values, farmer identifiers, or other private record values are copied into this document.

## Module inventory

| Module | UI evidence observed | Status |
|---|---|---|
| Home | Greeting, farmer count, queued uploads, recent activity, bottom navigation | Observed |
| Farmers | List, search field, All/Approved/Pending filters, New Farmer entry point | Observed |
| Farmer create | Basic information, phone, gender, identity type, address, document capture, plot linking, project consent, consent evidence, remarks, Submit Registration | Observed |
| Farmer detail/edit | Dedicated detail/edit page and its controls | Not evidenced in reviewed screenshots |
| Plots | List, search, New Plot entry point, plot cards and KML-upload indicator | Observed |
| Plot create | Survey/plot number, village/block, AWD baseline practice, irrigation, water condition, emission factor, rice variety, historical yields, boundary KML, land-deed documents, linked farmers, Save Draft, Submit Plot | Observed |
| Plot boundary | Create Boundary screen, Draw/GPS Walk modes, satellite/terrain selector, point counter, Undo/Clear, Save | Observed |
| Plot detail/edit | Dedicated detail/edit form and edit controls | Not evidenced in reviewed screenshots |
| AWD Reports | Report cards with season, status and quick stats | Observed |
| AWD report edit | Reporting period, AWD audit, report context, crop management, AWD implementation, soil/field, fertilizer/inputs, water/energy, monitoring/verification, field photos, field visits/audit logs, social/economic section, Save Draft, Submit Report | Observed |
| Profile | Navigation entry only; profile page contents and permissions | Not evidenced |
| Export/download | Export or download controls and resulting files | Not evidenced |
| Roles/permissions | Admin/coordinator role matrix and per-action permissions | Not evidenced |

## Automation implications

1. Treat the screenshot field labels as candidate labels only. At runtime, inspect the authenticated page and require a unique, visible, enabled control with an exact semantic label match before filling it.
2. Farmer identity/document fields and field photos are sensitive. Do not log their values, OCR text, document contents, or unmasked identifiers. Use synthetic fixtures for tests.
3. Farmer creation has document capture and project-consent evidence sections. Do not assume these are optional; inspect the live form's required indicators and validation before planning a submission.
4. Plot creation has dynamic historical-yield entries, KML/boundary workflows, land-deed images, and linked-farmer selection. These are separate capabilities; do not treat a generic form fill as completion of the boundary or document workflow.
5. AWD report editing has repeated date/visit/fertilizer inputs and field-photo evidence. Re-observe the form after adding/removing a repeated row and verify every requested value before requesting submission.
6. Save Draft and Submit are distinct visible actions in the evidence. Never infer that one is equivalent to the other. Require an explicit user-approved action, then independently verify the resulting record state.
7. Do not infer any route, export, edit permission, or role access from screenshots alone.

## Remaining evidence required

- Authenticated Farmer detail and edit screens, including permitted actions.
- Authenticated Plot detail/edit screens and actual boundary save/upload result.
- AWD report create flow and the exact behavior of Save Draft versus Submit Report.
- Profile page and role/permission evidence.
- Export/download controls and a sanitized sample result.
- Sanitized success/error states after create, edit, draft save, submit, document upload, KML upload, and report export.

## Validation status

- [x] Repository screenshots reviewed and visible module structures inventoried.
- [x] Sensitive sample values omitted from this document.
- [ ] UI inventory checked against a current authenticated session or sanctioned test account.
- [ ] Every permitted action exercised with synthetic/sanitized data.
- [ ] Side effects independently verified after each action.
- [ ] Physical/account-level validation recorded separately from CI.

**Current conclusion:** the repository screenshots establish useful UI evidence for Farmer creation, Plot creation/boundary capture, and AWD report editing. They do not establish live-account permissions or successful backend mutations. The connector must continue to report those capabilities as unverified until sanctioned runtime evidence exists.
