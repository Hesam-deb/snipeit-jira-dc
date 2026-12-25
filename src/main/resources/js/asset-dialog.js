/* Asset details, with editing and assignment for people who may change inventory. */
(function () {
  'use strict';

  const {el, request, status, button, labelled, select, tabs, pagedList, picker, optionPicker, assetLabel, lozenge, issueUrl} = SnipeIT;

  function dialog(title, className) {
    const opener = document.activeElement;
    const node = el('dialog', {class: 'snipeit-dialog ' + (className || ''), 'aria-label': title, 'data-snipeit-messages': ''},
      el('div', {class: 'snipeit-dialog-header'}, el('h2', {}, title),
        el('button', {type: 'button', class: 'snipeit-close', 'aria-label': 'Close', onclick: () => node.close()}, '×')));
    node.addEventListener('close', () => {
      node.remove();
      if (opener && opener.isConnected) opener.focus();
    });
    document.body.append(node);
    node.showModal();
    return node;
  }

  /** Resolves to true when confirmed. */
  function confirmDialog(title, text, action) {
    return new Promise(resolve => {
      const node = dialog(title, 'snipeit-confirm');
      node.append(el('p', {}, text), el('div', {class: 'snipeit-row'}, button(action, () => {
        resolve(true);
        node.close();
      }, 'aui-button-primary'), button('Cancel', () => node.close(), 'aui-button-link')));
      node.addEventListener('close', () => resolve(false));
    });
  }

  /** `where` holds the request parameters of the current issue or project; `context` is its /context answer. */
  async function openAsset(where, context, asset) {
    const node = dialog(assetLabel(asset));
    const content = el('div', {class: 'snipeit-dialog-content'}, 'Loading…');
    node.append(content);
    const path = 'assets/' + asset.ref;

    async function load(tab) {
      const details = await request('GET', path, where);
      const {summary, customized} = details;
      const hardware = asset.type === 'hardware';
      const view = tabs(assetLabel(asset), {
        'Details': body => body.append(el('table', {class: 'aui snipeit-fields'}, el('tbody', {}, ...details.fields.map(field =>
          el('tr', {}, el('th', {scope: 'row'}, field.label), el('td', {}, field.value)))))),
        'Edit': context.canWrite && editForm,
        [summary.assignee ? 'Check in' : 'Check out']: context.canWrite && hardware && (body => checkoutForm(body, summary.assignee)),
        [asset.type === 'licenses' ? 'Seats' : 'Assignments']: !hardware && assignments,
        'Maintenance': context.canWrite && hardware && repairTab((panel, form) => maintenance(panel, form, customized)),
        'Workshop': context.canWrite && hardware && customized && repairTab(workshop),
        'History': history,
        'Linked issues': context.assetSearch && tickets
      }, tab);
      content.replaceChildren(
        el('p', {class: 'snipeit-row snipeit-summary'}, lozenge(summary), summary.assignee ? 'Assigned to ' + summary.assignee : null,
          el('a', {href: summary.url, target: '_blank', rel: 'noopener noreferrer'}, 'Open in Snipe-IT ↗'),
          context.canWrite && hardware && customized && summary.assignee ? button('Print handover form', printForm) : null),
        view.element);
      return view;
    }

    /** Shows the address that `load` returns in a new tab. */
    async function inNewTab(load) {
      // Opened before the request: browsers block a window that opens later.
      const page = window.open('', '_blank');
      if (!page) throw new Error('Allow pop-ups for Jira to print.');
      try {
        page.opener = null;
        page.location = await load();
      } catch (e) {
        page.close();
        throw e;
      }
    }

    function printForm() {
      return inNewTab(async () => URL.createObjectURL(await request('POST', path + '/handover-form', where)));
    }

    async function labelUrl(repair) {
      return (await request('GET', `${path}/repairs/${repair}/label`, where)).url;
    }

    /** Shows the result on `tab`, or on the details when none is given. */
    async function change(method, subPath, body, tab) {
      const results = await request(method, path + subPath, where, body);
      const failures = (results || []).filter(result => result.error);
      (await load(tab)).focus();
      if (failures.length) {
        status(node, `${results.length - failures.length} of ${results.length} succeeded. ` + failures.map(result => result.error).join(' '), true);
      } else {
        status(node, 'Snipe-IT updated.');
      }
    }

    async function editForm(body) {
      body.append('Loading…');
      let fields;
      try {
        fields = await request('GET', path + '/edit', where);
      } catch (e) {
        body.replaceChildren();
        status(body, e.message, true);
        return;
      }
      if (!fields.length) {
        body.replaceChildren('No fields of this item are open for editing. A Jira administrator can choose them in the Snipe-IT settings.');
        return;
      }
      const inputs = fields.map(field => ({field, ...editInput(field)}));
      body.replaceChildren(...inputs.map(input => input.element), button('Save', async () => {
        // Send changes only: some values, such as formatted notes, cannot be read back exactly.
        const values = {};
        inputs.forEach(({field, value, initial}) => {
          if (JSON.stringify(value()) !== JSON.stringify(initial)) values[field.key] = value();
        });
        if (!Object.keys(values).length) throw new Error('Nothing was changed.');
        await change('PUT', '', values);
      }, 'aui-button-primary'));
    }

    function editInput(field) {
      if (field.type === 'status' || field.type === 'location') {
        const picker = optionPicker('options/' + (field.type === 'status' ? 'statuslabels' : 'locations'), where, {label: 'Change ' + field.label.toLowerCase()});
        const value = () => picker.values().length ? String(picker.values()[0].id) : null;
        return {element: picker.element, value, initial: null};
      }
      if (field.type === 'checkbox') {
        const current = field.value.split(',').map(value => value.trim());
        const boxes = field.choices.map(choice => ({choice, input: el('input', {type: 'checkbox', checked: current.includes(choice)})}));
        const value = () => boxes.filter(box => box.input.checked).map(box => box.choice);
        return {element: el('fieldset', {}, el('legend', {}, field.label), ...boxes.map(box => labelled(box.choice, box.input))), value, initial: value()};
      }
      let input;
      if (field.type === 'select') {
        input = select([''].concat(field.choices).map(choice => ({id: choice, name: choice})), field.value);
      } else if (field.type === 'textarea') {
        input = el('textarea', {class: 'textarea', rows: 4}, field.value);
      } else {
        input = el('input', {type: field.type, class: 'text', value: field.value});
      }
      return {element: labelled(field.label, input), value: () => input.value, initial: input.value};
    }

    function noteInput() {
      return el('input', {type: 'text', class: 'text'});
    }

    function checkoutForm(body, assignee) {
      const note = noteInput();
      if (assignee) {
        body.append(el('p', {}, `Take this item back from ${assignee}.`), labelled('Note', note),
          button('Check in', () => change('POST', '/checkin', {note: note.value}), 'aui-button-primary'));
        return;
      }
      const users = optionPicker('options/users', where, {label: 'Give it to'});
      body.append(users.element, labelled('Note', note), button('Check out', () => {
        if (!users.values().length) throw new Error('Choose a user.');
        return change('POST', '/checkout', {userId: users.values()[0].id, note: note.value});
      }, 'aui-button-primary'));
    }

    /** A tab that needs the choices for repairs first. */
    function repairTab(show) {
      return async body => {
        body.append('Loading…');
        try {
          const form = await request('GET', path + '/workshop', where);
          body.replaceChildren();
          show(body, form);
        } catch (e) {
          body.replaceChildren();
          status(body, e.message, true);
        }
      };
    }

    function dateInput() {
      const now = new Date();
      const today = [now.getFullYear(), now.getMonth() + 1, now.getDate()].map(part => String(part).padStart(2, '0')).join('-');
      return el('input', {type: 'date', class: 'text', value: today});
    }

    /** What is recorded about a repair. save() returns the id of the new maintenance. */
    function repairFields(form, customized) {
      const problem = el('input', {type: 'text', class: 'text', maxLength: 100, value: form.problem});
      const details = el('textarea', {class: 'textarea', rows: 2});
      const repair = form.types.find(type => type.name.toLowerCase() === 'repair');
      const type = select(form.types, repair && repair.id);
      const date = dateInput();
      return {
        element: el('div', {}, labelled('Problem', problem), labelled(customized ? 'Details for the workshop' : 'Details', details),
          el('div', {class: 'snipeit-row'}, labelled('Commit date', date), labelled('Type', type))),
        save: async () => (await request('POST', path + '/repairs', where,
          {typeId: Number(type.value), problem: problem.value, details: details.value || null, date: date.value})).id
      };
    }

    function repairList(customized) {
      const list = pagedList(offset => request('GET', path + '/repairs', Object.assign({offset}, where)), row =>
        el('div', {class: 'snipeit-asset', 'data-snipeit-messages': ''},
          el('div', {class: 'snipeit-asset-title'}, el('strong', {}, row.problem),
            row.sentAt ? button('Print label', () => inNewTab(() => labelUrl(row.id)), 'aui-button-link') : null),
          el('div', {class: 'snipeit-facts'}, ['Commit date ' + row.date, row.sentAt ? 'Sent ' + row.sentAt : customized && 'Not sent', row.workshop]
            .filter(Boolean).join(' · '))), 'No maintenances yet.');
      list.reload();
      return el('div', {class: 'snipeit-group'}, el('h3', {}, 'Maintenances'), list.element);
    }

    function maintenance(body, form, customized) {
      const fields = repairFields(form, customized);
      body.append(fields.element, button('Add maintenance', async () => {
        await fields.save();
        (await load('Maintenance')).focus();
        status(node, 'Maintenance added.' + (customized ? ' Send the device from the Workshop tab.' : ''));
      }, 'aui-button-primary'), repairList(customized));
    }

    function workshop(body, form) {
      const fields = repairFields(form, true);
      const saved = select([...form.waiting.map(row => ({id: row.id, name: `${row.date} · ${row.problem}`})), {id: '', name: 'New maintenance'}]);
      const showFields = () => { fields.element.hidden = saved.value !== ''; };
      saved.addEventListener('change', showFields);
      showFields();
      const suppliers = optionPicker('options/suppliers', where, {label: 'Workshop'});
      // Offers the usual ways, and whatever else is typed.
      const sentVia = picker({
        label: 'Sent by',
        load: async query => {
          const text = query.trim().slice(0, 100);
          const ways = form.sentVia.filter(way => way.toLowerCase().includes(text.toLowerCase()));
          return {items: text && !form.sentVia.includes(text) ? [...ways, text] : ways, nextOffset: -1};
        },
        choice: way => ({id: way, name: way})
      });
      const sentAt = dateInput();

      body.append(form.waiting.length ? labelled('Maintenance', saved) : '', fields.element, suppliers.element, sentVia.element, labelled('Date sent', sentAt),
        button('Send and print label', async () => {
          const [supplier] = suppliers.values();
          const [way] = sentVia.values();
          if (!supplier) throw new Error('Choose a workshop.');
          if (!sentAt.value) throw new Error('Choose the date sent.');
          let id = saved.value;
          let sent = false;
          try {
            await inNewTab(async () => {
              if (!id) id = await fields.save();
              await request('POST', `${path}/repairs/${id}/send`, where, {supplierId: supplier.id, sentVia: way ? way.name : null, sentAt: sentAt.value});
              sent = true;
              return labelUrl(id);
            });
          } catch (e) {
            if (!sent && id === saved.value) throw e;
            // Something was saved, so the form is loaded again: repeating it would make a second record.
            (await load('Workshop')).focus();
            throw new Error((sent ? 'Sent to the workshop, but the label did not open. Use "Print label" below. '
              : 'The maintenance was added, but not sent. Send it from here. ') + e.message);
          }
          (await load('Workshop')).focus();
          status(node, 'Sent to the workshop. The label can be printed again under Maintenances.');
        }, 'aui-button-primary'), repairList(true));
    }

    function assignments(body) {
      const selected = new Map();
      const isLicense = asset.type === 'licenses';
      const selectable = context.canWrite && asset.type !== 'consumables';
      const list = pagedList(offset => request('GET', path + '/assignments', Object.assign({offset}, where)), row => {
        const name = isLicense ? `Seat ${row.id}: ${row.name || 'Free'}` : row.name || 'Unknown';
        if (!selectable) return el('p', {}, name);
        const box = el('input', {type: 'checkbox', disabled: row.onAsset});
        box.addEventListener('change', () => box.checked ? selected.set(row.id, row) : selected.delete(row.id));
        return labelled(name, box);
      }, 'Nothing is assigned.');
      body.append(list.element);
      list.reload();
      if (!context.canWrite) return;

      const users = optionPicker('options/users', where, {label: 'Users', multiple: true});
      const note = noteInput();
      const send = (subPath, operations) => {
        if (!operations.length) throw new Error('Select at least one entry.');
        return change('POST', subPath, {operations, note: note.value}, isLicense ? 'Seats' : 'Assignments');
      };
      const seats = userIds => Array.from(selected.values(), (seat, i) => ({id: seat.id, userId: userIds[i], expectedUserId: seat.userId}));
      const actions = el('div', {class: 'snipeit-row'});
      if (isLicense) {
        actions.append(
          button('Assign selected seats', () => {
            const ids = users.values().map(user => user.id);
            if (!ids.length || ids.length !== selected.size) throw new Error('Select as many users as seats.');
            return send('/assignments', seats(ids));
          }),
          button('Release selected seats', () => send('/assignments', seats([]))));
      } else {
        actions.append(button('Check out to selected users', () =>
          send('/assignments', users.values().map(user => ({id: user.id, userId: user.id})))));
        if (asset.type === 'accessories') {
          actions.append(button('Check in selected', () => send('/returns', Array.from(selected.keys(), id => ({id})))));
        }
      }
      body.append(users.element, labelled('Note', note), actions);
    }

    function history(body) {
      const list = pagedList(offset => request('GET', path + '/history', Object.assign({offset}, where)), event =>
        el('div', {class: 'snipeit-asset'}, el('div', {class: 'snipeit-asset-title'}, el('strong', {}, event.action), el('span', {class: 'snipeit-facts'}, event.date)),
          [event.by, event.target, event.note].filter(Boolean).join(' · ')), 'No history.');
      body.append(list.element);
      list.reload();
    }

    function tickets(body) {
      const list = pagedList(offset => request('GET', path + '/tickets', Object.assign({offset}, where)), ticket =>
        el('div', {class: 'snipeit-asset snipeit-asset-title'}, el('a', {href: issueUrl(ticket.key)}, `${ticket.key}: ${ticket.summary}`),
          el('span', {class: 'aui-lozenge'}, ticket.status)), 'No linked issues.');
      body.append(list.element);
      list.reload();
    }

    try {
      await load();
    } catch (e) {
      content.replaceChildren();
      status(content, e.message, true);
    }
  }

  Object.assign(SnipeIT, {openAsset, confirmDialog});
}());
