![Snipe-IT for Jira Data Center: see and manage your assets without leaving the issue](docs/banner.png)

# Snipe-IT for Jira Data Center

See and manage your [Snipe-IT](https://snipeitapp.com) inventory from Jira issues: which laptop is this about, who has it, and what
happened to it before. Snipe-IT stays the system of record. The plugin reads it live and stores only references in Jira fields.

## What you need

- **Jira Data Center 11.3** (Java 21). Jira Service Management is optional. Jira Cloud is not supported.
- **Snipe-IT** 8.7.2 or 8.8.7, which this release was tested with, and an API token for it.

A normal Snipe-IT is enough. A [customized Snipe-IT](https://github.com/Hesam-deb/snipe-it-custom-changes), an unofficial
version, adds more. The plugin notices which one it is connected to and shows only what works with it:

| From a Jira issue | Normal Snipe-IT | Customized Snipe-IT |
| --- | :---: | :---: |
| Link hardware, licenses, accessories and consumables | ✓ | ✓ |
| See the reporter's assets, asset details and history | ✓ | ✓ |
| Search all assets, and find other issues about the same one | ✓ | ✓ |
| Let portal customers pick their own asset on a request form | ✓ | ✓ |
| Edit assets, check them in or out, assign license seats | ✓ | ✓ |
| Record a maintenance | ✓ | ✓ |
| Print the handover form | | ✓ |
| Send a device to a repair workshop and print its label | | ✓ |

## Install

1. Download the `.jar` file from the [latest release](../../releases).
2. In Jira, open **Administration → Manage apps → Upload app** and choose the file. If there is no upload button, start Jira with
   `-Dupm.plugin.upload.enabled=true` (in Docker, through `JAVA_TOOL_OPTIONS`).

Upgrading works the same way. From 0.2.5 or later, the connection, settings, user mappings and linked assets are kept.

## Set up

1. In Snipe-IT, create a user for the plugin only, give it the [permissions](#permissions-in-snipe-it) below, and create an API
   token as that user.
2. In Jira, open **Manage apps → Snipe-IT → Settings → Connection**. Enter the Snipe-IT address without `/api/v1`, and the token.
3. Under **Projects**, choose a project and enable Snipe-IT. Create an asset field, or pick an existing text field used for nothing else.
4. Add that field to the project's create and edit screens. For the portal, also add it to the request form, and tick the request
   type in the settings.
5. To change inventory from Jira, tick **Allow changing inventory from issues**. It is off by default, and can be limited to groups.

Jira users are matched to Snipe-IT users by email address. For people whose addresses differ, add a **User mapping**.

## Who can do what in Jira

| Who | Can |
| --- | --- |
| Anyone who can see the issue | See the reporter's and linked assets, details and history |
| Anyone who can edit the issue | Link and unlink assets |
| The same, if the project allows changing inventory, and in one of its groups if any are set | Edit the chosen fields, check in and out, assign seats, record maintenances, print forms, send to a workshop |
| Portal customers | See the titles of assets they may select |
| Jira administrators | Configure the plugin |

## Permissions in Snipe-IT

All changes reach Snipe-IT as the API token's user. Check-in and checkout notes name the issue and the Jira user.

| To | The token's user must be able to |
| --- | --- |
| Show and link inventory | View users, and each type of item you use |
| Change inventory | Edit, check in and check out those items |
| Record maintenances | Edit assets, and view maintenance types |
| Print handover forms (customized) | Create, edit and download documents |
| Send to a workshop (customized) | Edit assets, and view suppliers |

Whoever records a maintenance or sends a device needs a matching Snipe-IT user, who becomes the responsible person.

## Good to know

- Asset fields contain references such as `snipeit_hardware_42 snipeit_licenses_7`. Jira's own API, imports and automation can
  write to them without the plugin's checks.
- Bulk actions run one by one and report each failure; those that succeeded stay applied. Nothing is retried automatically.
- Snipe-IT allows 120 API requests per minute by default. Raise `API_THROTTLE_PER_MINUTE` there if users see "Too many requests".
- Snipe-IT has no API listing a user's consumables, so they are missing from the reporter's assets.
- After switching to the customized Snipe-IT, its features appear within ten minutes, or at once after **Verify and save**.
- Workshop labels open through a link that works for one hour without a login.
- On forms the plugin created, "Delivered by" becomes the Jira user who first prints them.

## Development

JDK 21 and Maven 3.9:

```text
mvn package                                     # build and unit tests
mvn jira:run                                    # Jira with Service Management at http://localhost:2990/jira
python3 tools/check-plugin-package.py target/snipeit-jira-dc-1.4.1.jar

npm install --prefix .tools/browser-tests playwright@1.55.0
NODE_PATH=.tools/browser-tests/node_modules node tools/browser-test.cjs
```

If Maven must go through a proxy, set it in `MAVEN_OPTS` and pass `-Daether.connector.http.useSystemProperties=true`.

| Package | Purpose |
| --- | --- |
| `client` | Snipe-IT HTTP client and asset references |
| `settings` | Connection, project settings, user mappings |
| `assets` | Who may do what, reading, editing and linking assets |
| `portal` | Optional Jira Service Management lookups |
| `rest` | `/rest/snipeit/1.0`, used by the scripts in `resources/js` |
| `web` | Page shells and display conditions |

## License

[MIT](LICENSE)

---

An independent project, not made or endorsed by Atlassian or Grokability. Jira is a trademark of Atlassian, and Snipe-IT of Grokability.
