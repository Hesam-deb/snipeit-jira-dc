# Changes

## 1.4.1 — unreleased

- First public release, under the MIT license.
- A simpler plugin icon.

## 1.4.0 — unreleased

- Works with a normal Snipe-IT as well as the customized one, and notices which it is connected to.
- With a normal Snipe-IT, maintenances can be recorded; handover forms and the "Workshop" tab are hidden, because it does not have them.
- The settings page tells administrators of a normal Snipe-IT what the customized one adds.

## 1.3.2 — unreleased

- New plugin icon: the Snipe-IT head with the Jira arrows as an eye tattoo.

## 1.3.1 — unreleased

- The plugin has its own icon in Manage apps.

## 1.3.0 — unreleased

- Asset details: the "Maintenance" tab records a maintenance in Snipe-IT, with its commit date and a link to the issue.
- Asset details: the "Workshop" tab sends a recorded or a new maintenance to a workshop, with its own date, and opens the label.
  Labels can be printed again there. Needs the Snipe-IT version with documents.
- Pickers show the chosen item below the search box, not above its label.

## 1.2.0 — unreleased

- Asset details: "Print handover form" opens the PDF for whoever holds the asset. Checking out in Jira already creates the form;
  if there is none, printing creates it. Needs the Snipe-IT version with documents.
- "Delivered by" on that form names the Jira user, not the API token's user.

## 1.1.0 — unreleased

Easier screens. Settings and stored data are unchanged.

- Issue panel: linked assets come first, empty groups are hidden, and name, manufacturer and model are visible without opening
  "Hardware details". The filter sits above the reporter's assets.
- Jira's Details block shows asset names instead of `snipeit_hardware_42`, and editing the field there uses the picker.
- Asset details: tabs instead of a long page. Only the possible action, check in or check out, is offered.
- Asset search is a table with status and assignee, with a link back to the project.
- Settings: tabs, a save bar that stays in view, a warning before unsaved changes are lost, and options hidden while they have no effect.
- Pickers mark what is chosen, close on Escape or a click elsewhere, and work with the arrow keys. Enter no longer submits the Jira form.
- Jira shows Hesam Jaber as the plugin's vendor.

## 1.0.0 — unreleased

Rewritten for Jira 11.3 and Java 21. Jira 10 is no longer supported.

- Connection, project settings, user mappings and linked assets carry over from 0.2.5 and later.
- Fixed: checking out accessories was always rejected by Snipe-IT.
- Fixed: portal-only customers could not use the asset picker.
- Fixed: changing a license, accessory or consumable cleared its company in Snipe-IT.
- Fixed: names and notes with characters such as `&` were shown, and saved back, HTML-escaped.
- Fixed: the edit form offered values Snipe-IT does not accept, such as "36 months" or "1,234.00".
- Fixed: missing category names, license seat counts and consumable users.
- List and checkbox custom fields only accept their listed choices.
- The edit form sends only what changed.
- Linked assets lists every linked asset, also those the reporter holds, so each can be unlinked there.
- Connection and project settings are on one page, `/plugins/servlet/snipeit/admin`.

## 0.3.3 — 2026-11-02

- The issue panel footer (at the bottom, below the reporter and linked-asset sections) holds
  the reporter-assets search field, the **Refresh assets** button, and the
  **Search assets and linked tickets** link.
- Hardware rows identify the asset on the link itself: asset tag and category (for example
  “IT-0043 · Laptops”) in reporter lists, asset search, pickers, unlink controls, and the
  details dialog title. Portal pickers are unchanged.
- The name, manufacturer, and model number moved into a compact **Hardware details** dropdown
  on each row, collapsed by default, in the issue panel, asset search page, and portal/Jira
  pickers. Missing values still show “Not set”.
- Tighter issue-panel spacing: section margins, row separators, and the footer rhythm were
  cleaned up.

## 0.3.2 — 2026-11-01

- The issue panel no longer renders (and no longer shows an error or Retry) on issues in
  projects where Snipe-IT is disabled or the connection is not configured.
- New “Linked assets” panel section (on by default, controllable via “Show linked assets on
  issues” in project settings): assets linked through the picker but not owned by the reporter
  are visible again, with an unlink action for agents and per-item error reporting. Assets the
  reporter list already marks as linked are not duplicated.
- Project settings show saved category restrictions with their real Snipe-IT category names
  instead of “Category 12”; unresolved categories fall back to the numbered label.
- Status and error messages (“Snipe-IT updated.”, “Project settings saved.”, action failures)
  replace the previous message instead of stacking copies.
- Chip remove controls are ✕ icon buttons whose accessible name names the removed item, so
  screen readers no longer announce every chip as “Remove”.
- The issue panel carries a standard collapsible “Snipe-IT assets” header again, and its
  loading text is translatable.

## 0.3.1 — 2026-11-01

- Show manufacturer, model number, and asset tag on hardware entries in reporter lists,
  asset search, and agent pickers. Missing values show “Not set”.
- Include model number in asset details and allow searching reporter hardware by manufacturer
  or model number.
- Hide the linked-assets section and its generic heading on issue pages, keeping reporter
  assignments and direct linking visible. Existing links can be edited in the native Jira form.

## 0.3.0 — 2026-11-01

- Show the issue reporter’s assigned hardware, licenses, and accessories automatically,
  with the reporter’s name, grouped lists, search, and independent pagination.
- Link assigned assets directly to compatible fields. Preserve multi-value selections,
  confirm single-value replacements, mark existing links, and enforce category and edit permissions.
- Refresh the current issue/reporter and live assignments; retry failed reads per list.
- Explain missing reporters, unmatched Snipe-IT users, category-filtered pages, and the absence
  of a Snipe-IT user-consumables endpoint.
- Ignore obsolete search responses immediately when input changes. Remove empty-page messages
  when later pages contain results and expose accessible loading states.
- Trim email whitespace while retaining exact, case-insensitive matching and ambiguity rejection.
  Restrict local assigned-inventory search to visible identity fields.
- Add reporter-specific backend/browser regression coverage and GitHub Actions build verification.
- Establish private Git version control with the original 0.2.5 source preserved as a baseline.

Built for Jira/JSM 10.7 and Java 17. Live Jira/JSM/Snipe-IT acceptance is pending.

## 0.2.5 — existing baseline

Jira-managed secret storage, connection verification, startup fixes, native asset fields,
project/portal configuration, inventory details, assignments, history, and linked-ticket search.
