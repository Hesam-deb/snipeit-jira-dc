# Ideas for later

Not planned work, in suggested order. Updated 2026-12-25, after 1.4.0.

**Goal:** daily work happens in Jira, and Snipe-IT is opened as rarely as possible.

Before any of these: try 1.4.0 on real issues with one or two colleagues. Their feedback may change this list.

**Done in 1.2.0:** hand over an asset in Jira and print its form there.

**Done in 1.3.0:** record a maintenance in Jira, send it to a workshop with its own date, and print the label there.

**Done in 1.4.0:** works with a normal Snipe-IT too, and hides what it does not have.

## Fewer visits to Snipe-IT

1. **Suggest the reporter when checking out.** "Give it to" starts with the person who opened the issue. Small change.
2. **Fill in the form before printing.** Delivery location, time and condition in the Jira window, saved on the unsigned form.
   Today only the Snipe-IT preview can do this.
3. **One form for several assets.** Hand over all assets linked to the issue at once, with one form and one signature.
   Today each checkout in Jira makes its own form.
4. **Signature status.** Show "Waiting for signature" or "Signed" next to an asset. Snipe-IT's API already returns this.
5. **Signed form on the issue.** Attach the signed PDF to the issue, or upload the scan in Jira and mark the form as signed.
   The form holds personal details, so first decide who may see it.
6. **New or already held.** Mark which of the reporter's assets are not signed for yet, as on Snipe-IT's Create Document page.
7. **Return form.** Print a form when an asset is checked in, for the person's own record.

## Other

8. **Problem-device warning.** A note on the issue such as "4th issue for this laptop in 6 months", to help choose between
   repair and replacement. The plugin can already find an asset's linked issues.
9. **List of user mappings.** Settings can add and remove a mapping but not show which exist.

## On the Snipe-IT side

10. **Reminders for unsigned forms.** A daily email listing handover documents left unsigned for more than a few days.
11. **Leaving-employee checklist.** One page with everything a person holds, one return form with one signature, and one
    button to check it all in.

Decided: the plugin stays English only.
