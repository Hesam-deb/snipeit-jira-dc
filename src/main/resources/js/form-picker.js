/* Replaces the text box of an asset field with a picker on Jira forms and portal request forms. */
(function () {
  'use strict';

  const {el, request, select, capitalize, labelled, picker, assetLabel, onContent, ready, refs, TYPES} = SnipeIT;
  const FIELDS = 'textarea[name^="customfield_"], input[type="text"][name^="customfield_"]';
  const contexts = new Map();

  /** Request parameters for the form an input belongs to, or null when it is not an issue form. */
  function whereIs(form) {
    const portal = location.pathname.match(/\/portal\/(\d+)\/(?:create|group\/\d+\/create)\/(\d+)/);
    if (portal) return {portalId: portal[1], requestTypeId: portal[2]};
    const project = form.querySelector('[name="pid"]');
    if (project && project.value) return {projectId: project.value};
    const issue = form.querySelector('input[name="id"]');
    if (issue && issue.value) return {issueId: issue.value};
    // Editing a value in place on the issue page; that form names no issue, but the panel does.
    const panel = form.closest('.editable-field') && document.querySelector('.snipeit-panel');
    return panel ? {issueKey: panel.dataset.issueKey} : null;
  }

  function loadContext(where) {
    const key = JSON.stringify(where);
    // Projects without Snipe-IT answer 404 and simply keep their text boxes.
    if (!contexts.has(key)) contexts.set(key, request('GET', 'context', where).catch(() => ({fields: []})));
    return contexts.get(key);
  }

  /** The portal is a React app, which only notices values set through the native setter. */
  function setValue(input, value) {
    Object.getOwnPropertyDescriptor(Object.getPrototypeOf(input), 'value').set.call(input, value);
    input.dispatchEvent(new Event('input', {bubbles: true}));
    input.dispatchEvent(new Event('change', {bubbles: true}));
  }

  function attach(input, field, where) {
    const type = select(TYPES.filter(id => field.types.includes(id)).map(id => ({id, name: capitalize(id)})));
    const required = input.required;
    const assets = picker({
      label: 'Search assets',
      multiple: field.multiple,
      controls: field.types.length > 1 ? labelled('Type', type) : null,
      selected: refs(input.value).map(ref => ({id: ref, name: ref})),
      load: (query, offset) => request('GET', 'assets', Object.assign({fieldId: field.id, type: type.value, query, offset}, where)),
      choice: asset => ({id: asset.ref, name: assetLabel(asset), detail: asset.assetTag ? asset.title : null}),
      onChange: chosen => {
        setValue(input, chosen.map(asset => asset.id).join(' '));
        validate();
      }
    });
    type.addEventListener('change', assets.search);

    // The hidden text box cannot show the browser's "required" message, so the search box does.
    function validate() {
      assets.input.setCustomValidity(required && !input.value ? 'Select an asset.' : '');
    }

    input.required = false;
    input.after(el('div', {class: 'snipeit-form-picker'}, assets.element));
    // Before hiding: Jira ends an edit in place when the focus leaves its form.
    if (document.activeElement === input) assets.input.focus();
    input.hidden = true;
    input.style.display = 'none';
    validate();
    assets.values().forEach(chosen => request('GET', `assets/${chosen.id}/summary`, Object.assign({fieldId: field.id}, where))
      .then(asset => assets.rename(chosen.id, assetLabel(asset)), () => assets.rename(chosen.id, `Unavailable (${chosen.id})`)));
  }

  ready(() => onContent(() => {
    document.querySelectorAll(FIELDS).forEach(async input => {
      const where = input.form && !input.dataset.snipeit && whereIs(input.form);
      if (!where) return;
      input.dataset.snipeit = 'checked';
      const field = (await loadContext(where)).fields.find(candidate => candidate.id === input.name && !candidate.error);
      if (field && input.isConnected) attach(input, field, where);
    });
  }));
}());
