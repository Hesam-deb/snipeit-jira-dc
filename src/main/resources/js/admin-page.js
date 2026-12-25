/* Administration: connection, project settings and user mappings. */
(function () {
  'use strict';

  const {el, request, status, button, labelled, select, capitalize, tabs, optionPicker, ready, TYPES} = SnipeIT;
  const CUSTOMIZED = 'https://github.com/Hesam-deb/snipe-it-custom-changes';
  let unsaved = () => false;

  function checkbox(label, checked) {
    const input = el('input', {type: 'checkbox', checked});
    return {element: labelled(label, input), input, get checked() { return input.checked; }};
  }

  function textInput(value, attributes) {
    return el('input', Object.assign({type: 'text', class: 'text long-field', value: value || ''}, attributes));
  }

  function card(...children) {
    return el('section', {class: 'snipeit-card', 'data-snipeit-messages': ''}, ...children);
  }

  /** Shows `content` only while the checkbox is ticked. */
  function showWhen(box, content) {
    const update = () => { content.hidden = !box.checked; };
    box.input.addEventListener('change', update);
    update();
    return content;
  }

  function group(title, ...children) {
    return el('section', {class: 'snipeit-group'}, el('h3', {}, title), ...children);
  }

  function help(text) {
    return el('p', {class: 'snipeit-muted'}, text);
  }

  /** Tells administrators of a normal Snipe-IT what the customized one adds. */
  function editionNotice() {
    const notice = el('div', {class: 'snipeit-notice', hidden: true},
      el('strong', {}, 'Do more from Jira with the customized Snipe-IT'),
      el('p', {}, 'You are connected to a normal Snipe-IT, and everything shown here works with it. A free, unofficial version of Snipe-IT '
        + 'adds handover forms to print and sign, and sending devices to a repair workshop with a printed label.'),
      el('a', {href: CUSTOMIZED, target: '_blank', rel: 'noopener noreferrer'}, 'See the customized Snipe-IT on GitHub ↗'));
    return {
      element: notice,
      async refresh() {
        try {
          notice.hidden = (await request('GET', 'admin/edition')).customized;
        } catch (e) {
          notice.hidden = true; // Not connected; the connection card explains why when it is saved.
        }
      }
    };
  }

  function connectionCard(overview, saved) {
    const url = textInput(overview.baseUrl, {type: 'url', placeholder: 'https://assets.example.com'});
    const token = textInput('', {type: 'password', autocomplete: 'new-password'});
    const section = card(
      help('Jira reads and changes inventory as the Snipe-IT user this token belongs to.'),
      labelled('Snipe-IT address, without /api/v1', url),
      labelled(overview.baseUrl ? 'API token (leave blank to keep the saved one)' : 'API token', token),
      button('Verify and save', async () => {
        await request('PUT', 'admin/connection', {}, {baseUrl: url.value, apiToken: token.value});
        token.value = '';
        status(section, 'Connection verified and saved.');
        await saved();
      }, 'aui-button-primary'));
    return section;
  }

  function mappingCard() {
    const username = textInput();
    const users = optionPicker('admin/options/users', {}, {label: 'Snipe-IT user'});
    const path = () => {
      if (!username.value.trim()) throw new Error('Enter a Jira username.');
      return 'admin/user-mappings/' + encodeURIComponent(username.value.trim());
    };
    const section = card(
      help('Jira users are matched to Snipe-IT users by email address. Add a mapping only for people whose addresses differ.'),
      labelled('Jira username', username), users.element, el('div', {class: 'snipeit-row'},
        button('Save mapping', async () => {
          const user = users.values()[0];
          if (!user) throw new Error('Choose a Snipe-IT user.');
          await request('PUT', path(), {}, {snipeUserId: user.id});
          status(section, 'Mapping saved.');
        }, 'aui-button-primary'),
        button('Remove mapping', async () => {
          await request('DELETE', path());
          status(section, 'Mapping removed. This user is matched by email again.');
        })));
    return section;
  }

  function projectCard(overview) {
    const project = select([{id: '', name: 'Choose a project'}].concat(overview.projects));
    const editor = el('div', {});
    const section = card(help('Snipe-IT is set up per project.'), labelled('Project', project), editor);
    let shown = '';
    project.addEventListener('change', async () => {
      const id = project.value;
      if (unsaved() && !window.confirm('Discard the unsaved changes to this project?')) {
        project.value = shown;
        return;
      }
      shown = id;
      unsaved = () => false;
      editor.replaceChildren();
      status(section);
      if (!id) return;
      try {
        const view = await request('GET', 'admin/projects/' + id);
        if (project.value === id) editor.replaceChildren(projectEditor(overview, view));
      } catch (e) {
        status(section, e.message, true);
      }
    });
    return section;
  }

  function projectEditor(overview, {settings, requestTypes, categoryNames}) {
    const enabled = checkbox('Enable Snipe-IT in this project', settings.enabled);
    const showReporter = checkbox('Show the reporter’s assets on issues', settings.showReporter);
    const showLinkedAssets = checkbox('Show linked assets on issues', settings.showLinkedAssets);
    const assetSearch = checkbox('Allow asset search and finding linked issues', settings.assetSearch);
    const portalAllAssets = checkbox('Let portal customers choose any asset, not only their own', settings.portalAllAssets);
    const allowWrites = checkbox('Allow changing inventory from issues', settings.allowWrites);
    const writeGroups = textInput(settings.writeGroups.join(', '));
    const titleTemplate = textInput(settings.titleTemplate);
    const editable = overview.editableFields.map(field => ({id: field.id, box: checkbox(field.name, settings.editableFields.includes(field.id))}));
    const custom = customFields(overview, settings);
    const fields = [];
    const fieldList = el('div', {});
    const noFields = help('No asset field yet. Without one, assets cannot be linked to issues.');

    function addField(field) {
      const editor = fieldEditor(field, overview, requestTypes, categoryNames, () => {
        fields.splice(fields.indexOf(editor), 1);
        editor.element.remove();
        noFields.hidden = fields.length > 0;
      });
      fields.push(editor);
      noFields.hidden = true;
      fieldList.append(editor.element);
    }

    settings.fields.forEach(addField);
    const newField = fieldId => ({fieldId, multiple: true, types: ['hardware'], categories: [], requestTypes: [], requestCategories: {}});
    const newName = textInput('Snipe-IT assets');

    function collect() {
      return {
        projectId: settings.projectId,
        enabled: enabled.checked,
        showReporter: showReporter.checked,
        showLinkedAssets: showLinkedAssets.checked,
        assetSearch: assetSearch.checked,
        portalAllAssets: portalAllAssets.checked,
        allowWrites: allowWrites.checked,
        writeGroups: writeGroups.value.split(',').map(name => name.trim()).filter(Boolean),
        visibleFields: custom.visible(),
        editableFields: editable.filter(field => field.box.checked).map(field => field.id).concat(custom.editable()),
        titleTemplate: titleTemplate.value,
        fields: fields.map(field => field.value())
      };
    }

    // Compared as text; settings that cannot be collected yet, such as a field without types, count as changed.
    const snapshot = () => {
      try {
        return JSON.stringify(collect());
      } catch (e) {
        return e.message;
      }
    };
    let saved = snapshot();
    const notice = el('span', {class: 'snipeit-unsaved', hidden: true}, 'Unsaved changes');
    const bar = el('div', {class: 'snipeit-savebar', 'data-snipeit-messages': ''}, button('Save project settings', async () => {
      const change = collect();
      await request('PUT', 'admin/projects', {}, change);
      saved = JSON.stringify(change);
      notice.hidden = !unsaved();
      status(bar, 'Project settings saved.');
    }, 'aui-button-primary'), notice);
    unsaved = () => snapshot() !== saved;

    const editor = el('div', {},
      enabled.element,
      showWhen(enabled, el('div', {},
        group('On issues', showLinkedAssets.element, showReporter.element, assetSearch.element),
        group('Asset fields',
          help('Linked assets are stored in Jira text fields. After adding one here, put it on the project’s create and edit screens, and on portal request forms.'),
          noFields, fieldList,
          el('div', {class: 'snipeit-row snipeit-add'},
            labelled('New field name', newName),
            button('Create field', async () => {
              const created = await request('POST', 'admin/fields', {}, {projectId: settings.projectId, name: newName.value});
              overview.textFields.push(created);
              addField(newField(created.id));
            }),
            button('Use an existing text field', () => {
              if (!overview.textFields.length) throw new Error('Jira has no text fields yet. Create one instead.');
              addField(newField(overview.textFields[0].id));
            }, 'aui-button-link'))),
        requestTypes.length ? group('Customer portal', portalAllAssets.element) : null,
        group('Asset details',
          labelled('Asset title', titleTemplate),
          help('A Mustache template, for example {{name}} · {{asset_tag}} · {{model.name}}'),
          custom.element),
        group('Changing inventory', allowWrites.element,
          showWhen(allowWrites, el('div', {},
            labelled('Only these Jira groups, comma separated (blank: everyone who can edit the issue)', writeGroups),
            el('fieldset', {}, el('legend', {}, 'Fields that may be edited'), el('div', {class: 'snipeit-grid'}, ...editable.map(field => field.box.element)))))))),
      bar);
    // After the controls have handled the event themselves.
    ['input', 'change', 'click'].forEach(type => editor.addEventListener(type, () => setTimeout(() => { notice.hidden = !unsaved(); })));
    return editor;
  }

  /** Snipe-IT custom fields to show, each optionally editable. */
  function customFields(overview, settings) {
    const standard = overview.editableFields.map(field => field.id);
    const rows = new Map();
    const list = el('div', {});

    function add(key, name, editable) {
      if (rows.has(key)) return;
      const box = checkbox('Editable', editable);
      const row = el('div', {class: 'snipeit-row'}, el('strong', {}, name), box.element, button('Remove', () => {
        rows.delete(key);
        row.remove();
      }, 'aui-button-link'));
      rows.set(key, box);
      list.append(row);
    }

    settings.visibleFields.filter(key => !standard.includes(key)).forEach(key => add(key, key, settings.editableFields.includes(key)));
    const picker = optionPicker('admin/options/fields', {}, {
      label: 'Add a Snipe-IT custom field',
      onChange: chosen => {
        chosen.forEach(field => add(field.field, field.name, false));
        picker.clear();
      }
    });
    return {
      element: el('fieldset', {}, el('legend', {}, 'Also show these Snipe-IT custom fields'), list, picker.element),
      visible: () => Array.from(rows.keys()),
      editable: () => Array.from(rows).filter(([, box]) => box.checked).map(([key]) => key)
    };
  }

  function fieldEditor(field, overview, requestTypes, categoryNames, remove) {
    const jiraField = select(overview.textFields, field.fieldId);
    const multiple = checkbox('Allow several assets', field.multiple);
    const types = TYPES.map(type => ({type, box: checkbox(capitalize(type), field.types.includes(type))}));
    const categoryPicker = (label, ids) => optionPicker('admin/options/categories', {}, {
      label, multiple: true, selected: (ids || []).map(id => ({id, name: categoryNames[id] || 'Category ' + id}))
    });
    const ids = picker => picker.values().map(category => Number(category.id));
    const categories = categoryPicker('Only these categories (none: all)', field.categories);
    const requests = requestTypes.map(type => {
      const box = checkbox(type.name, field.requestTypes.includes(type.id));
      const narrowed = categoryPicker('Only these categories on this request type', field.requestCategories[type.id]);
      const filter = showWhen(box, el('details', {open: narrowed.values().length > 0}, el('summary', {}, 'Limit categories'), narrowed.element));
      return {id: type.id, box, narrowed, element: el('div', {}, box.element, filter)};
    });
    const shown = () => requests.filter(type => type.box.checked);

    return {
      element: el('fieldset', {class: 'snipeit-field'},
        el('div', {class: 'snipeit-row snipeit-add'}, labelled('Jira text field', jiraField), button('Remove', remove, 'aui-button-link')),
        multiple.element,
        el('fieldset', {}, el('legend', {}, 'What can be chosen'),
          el('div', {class: 'snipeit-row'}, ...types.map(type => type.box.element)), categories.element),
        requests.length ? el('fieldset', {}, el('legend', {}, 'Portal request types with this field'),
          el('div', {class: 'snipeit-grid'}, ...requests.map(type => type.element))) : null),
      value() {
        const chosen = types.filter(type => type.box.checked).map(type => type.type);
        if (!chosen.length) throw new Error('Select at least one inventory type for every asset field.');
        return {
          fieldId: jiraField.value,
          multiple: multiple.checked,
          types: chosen,
          categories: ids(categories),
          requestTypes: shown().map(type => type.id),
          requestCategories: Object.fromEntries(shown().map(type => [type.id, ids(type.narrowed)]).filter(([, list]) => list.length))
        };
      }
    };
  }

  ready(async () => {
    const page = document.getElementById('snipeit-admin');
    try {
      const overview = await request('GET', 'admin');
      const notice = editionNotice();
      page.replaceChildren(notice.element, tabs('Snipe-IT settings', {
        'Projects': panel => panel.append(projectCard(overview)),
        'User mapping': panel => panel.append(mappingCard()),
        'Connection': panel => panel.append(connectionCard(overview, notice.refresh))
      }, overview.baseUrl ? 'Projects' : 'Connection').element);
      if (overview.baseUrl) notice.refresh();
      window.addEventListener('beforeunload', event => {
        if (unsaved()) event.preventDefault();
      });
    } catch (e) {
      page.replaceChildren();
      status(page, e.message, true);
    }
  });
}());
