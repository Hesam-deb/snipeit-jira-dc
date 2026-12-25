/* Project page to search inventory and see which issues mention an asset. */
(function () {
  'use strict';

  const {el, request, status, button, labelled, select, capitalize, pagedList, searchInput, assetLabel, assetFacts, lozenge, openAsset, ready, TYPES} = SnipeIT;

  ready(async () => {
    const page = document.getElementById('snipeit-search');
    const where = {projectId: new URLSearchParams(location.search).get('projectId')};
    try {
      const context = await request('GET', 'context', where);
      const types = TYPES.filter(type => context.fields.some(field => field.types.includes(type)));
      if (!context.assetSearch || !types.length) throw new Error('Asset search is not available for this project.');
      const type = select(types.map(id => ({id, name: capitalize(id)})));
      const query = searchInput(() => list.reload(), 'Name, asset tag, serial…');
      const results = el('div', {});
      let list;

      function showType() {
        const hardware = type.value === 'hardware';
        const load = offset => request('GET', 'assets', Object.assign({type: type.value, query: query.value, offset}, where));
        list = pagedList(load, asset => el('tr', {'data-snipeit-messages': ''}, ...[
          button(assetLabel(asset), () => openAsset(where, context, asset), 'aui-button-link'),
          ...(hardware ? [assetFacts(asset), lozenge(asset), asset.assignee] : [asset.category, asset.manufacturer])
        ].map(cell => el('td', {}, cell || '—'))), 'No matching assets.',
        hardware ? ['Asset', 'Name and model', 'Status', 'Assigned to'] : ['Name', 'Category', 'Manufacturer']);
        results.replaceChildren(list.element);
        list.reload();
      }

      type.addEventListener('change', showType);
      page.replaceChildren(el('div', {class: 'snipeit-row snipeit-filters'}, labelled('Type', type), labelled('Search', query)), results);
      showType();
      query.focus();
    } catch (e) {
      page.replaceChildren();
      status(page, e.message, true);
    }
    // The way back, as this page has no project sidebar. Not worth an error when Jira does not answer.
    request('GET', '../../api/2/project/' + encodeURIComponent(where.projectId))
      .then(project => page.before(el('p', {class: 'snipeit-back'}, el('a', {href: SnipeIT.issueUrl(project.key)}, '‹ Back to ' + project.name))), () => {});
  });
}());
