/* The "Snipe-IT assets" panel on an issue. */
(function () {
  'use strict';

  const {el, request, status, button, capitalize, pagedList, searchInput, assetLabel, assetRow, openAsset,
    confirmDialog, onContent, ready, pageUrl, refs, TYPES} = SnipeIT;

  async function render(panel) {
    const where = {issueKey: panel.dataset.issueKey};
    const refresh = () => render(panel);
    let context;
    try {
      context = await request('GET', 'context', where);
    } catch (e) {
      panel.replaceChildren(button('Retry', refresh));
      status(panel, e.message, true);
      return;
    }
    const open = asset => openAsset(where, context, asset);
    const footer = el('div', {class: 'snipeit-footer'});
    const sections = [];

    if (context.showLinkedAssets) sections.push(linkedSection());
    if (context.showReporter) sections.push(reporterSection());
    if (context.assetSearch) footer.append(el('a', {href: pageUrl('search?projectId=' + context.projectId)}, 'Search all assets'));
    footer.append(button('Refresh', refresh, 'aui-button-link'));
    panel.replaceChildren(...sections, footer);
    context.fields.filter(field => field.error).forEach(field => status(panel, field.error, true));
    if (!context.fields.length) status(panel, 'No asset fields are configured for this project.');

    async function save(field, keys) {
      await request('PUT', 'linked-assets', where, {fieldId: field.id, value: keys.join(' '), expected: field.value});
      await refresh();
    }

    function linkActions(asset) {
      return context.fields
        .filter(field => !field.error && field.types.includes(asset.type) && (!field.categories.length || field.categories.includes(asset.categoryId)))
        .map(field => {
          const linked = refs(field.value);
          if (linked.includes(asset.ref)) return el('span', {class: 'snipeit-linked'}, 'Linked to ' + field.name);
          if (!context.canLink) return null;
          return button('Link to ' + field.name, async () => {
            const replaces = !field.multiple && linked.length;
            if (replaces && !await confirmDialog('Replace linked asset', `Replace the asset in ${field.name} with ${assetLabel(asset)}?`, 'Replace')) return;
            await save(field, field.multiple ? linked.concat(asset.ref) : [asset.ref]);
          }, 'aui-button-compact');
        });
    }

    function reporterSection() {
      const section = el('section', {class: 'snipeit-section'}, el('h3', {}, context.reporter ? `${context.reporter}’s assets` : 'Reporter’s assets'));
      if (!context.reporter) {
        status(section, 'This issue has no reporter.');
        return section;
      }
      const types = TYPES.filter(type => type !== 'consumables' && context.fields.some(field => field.types.includes(type)));
      if (!types.length) return section;
      const query = searchInput(reload, 'Filter these assets');
      query.setAttribute('aria-label', 'Search reporter’s assets');
      query.hidden = true;
      // The first page of every type comes from one request, which looks the reporter up once.
      let firstPages;
      const lists = types.map(type => pagedList(
        async offset => (await (offset ? load({type, offset}) : firstPages))[type],
        asset => assetRow(asset, () => open(asset), ...linkActions(asset)),
        ''));
      const groups = types.map((type, i) => el('div', {hidden: true}, el('h4', {}, capitalize(type)), lists[i].element));

      function load(params) {
        return request('GET', 'reporter-assets', Object.assign({query: query.value}, params, where));
      }

      async function reload() {
        const filtered = query.value !== '';
        const current = firstPages = load({});
        lists.forEach(list => list.reload());
        status(section, 'Loading…');
        try {
          const pages = await current;
          if (current !== firstPages) return;
          const empty = types.map(type => !pages[type].items.length && pages[type].nextOffset < 0);
          groups.forEach((group, i) => { group.hidden = empty[i]; });
          const none = empty.every(Boolean);
          query.hidden = none && !filtered;
          status(section, !none ? '' : filtered ? 'No matching assets.' : 'Nothing is assigned to this person in Snipe-IT.');
        } catch (e) {
          // One explanation, such as an unknown reporter, instead of one per type.
          if (current !== firstPages) return;
          groups.forEach(group => { group.hidden = true; });
          status(section, e.message, true);
        }
      }

      section.append(query, ...groups);
      reload();
      return section;
    }

    function linkedSection() {
      const body = el('div', {}, 'Loading…');
      const section = el('section', {class: 'snipeit-section'}, el('h3', {}, 'Linked to this issue'), body);
      request('GET', 'linked-assets', where).then(links => {
        body.replaceChildren();
        if (!links.length) status(body, 'No assets are linked yet.');
        context.fields.forEach(field => {
          const own = links.filter(link => link.fieldId === field.id);
          nameInDetails(field, own);
          if (!own.length) return;
          if (context.fields.length > 1) body.append(el('h4', {}, field.name));
          body.append(...own.map(link => {
            const name = linkName(link);
            const unlink = context.canLink ? button('Unlink', () => save(field, refs(field.value).filter(ref => ref !== link.ref)), 'aui-button-link') : null;
            if (unlink) unlink.setAttribute('aria-label', `Unlink ${name} from ${field.name}`);
            return link.asset
              ? assetRow(link.asset, () => open(link.asset), unlink)
              : el('div', {class: 'snipeit-asset', 'data-snipeit-messages': ''}, `${link.ref}: ${link.error} `, unlink);
          }));
        });
      }).catch(e => {
        body.replaceChildren();
        status(body, e.message, true);
      });
      return section;
    }

    function linkName(link) {
      return link.asset ? assetLabel(link.asset) : link.ref;
    }

    /** Jira's Details block shows the stored references; show names there instead. */
    function nameInDetails(field, links) {
      const value = document.getElementById(field.id + '-val');
      const text = value && Array.from(value.childNodes).find(node => node.nodeType === Node.TEXT_NODE && node.data.trim());
      if (!text || !(value.dataset.snipeit || refs(text.data).join(' ') === field.value)) return;
      value.dataset.snipeit = 'named';
      text.data = links.map(linkName).join(', ') || 'None';
    }
  }

  ready(() => onContent(() => {
    document.querySelectorAll('.snipeit-panel:not([data-ready])').forEach(panel => {
      panel.dataset.ready = 'true';
      render(panel);
    });
  }));
}());
