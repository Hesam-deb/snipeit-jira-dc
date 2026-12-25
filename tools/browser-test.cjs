// Exercises the real front end against mocked REST endpoints; no Jira or Snipe-IT is needed.
// NODE_PATH=.tools/browser-tests/node_modules node tools/browser-test.cjs
const {chromium} = require('playwright');
const fs = require('node:fs');
const assert = require('node:assert/strict');

const resource = path => fs.readFileSync(`${__dirname}/../src/main/resources/${path}`, 'utf8');
const FIELD = {id: 'customfield_1', name: 'Device', multiple: true, types: ['hardware', 'licenses'], categories: [], value: 'snipeit_hardware_1'};
const NASTY = '<img src=x onerror=window.pwned=1>';
const asset = (id, tag) => ({ref: 'snipeit_hardware_' + id, type: 'hardware', title: NASTY + id, categoryId: 7, category: 'Laptops',
  assetTag: tag, status: 'Ready', statusMeta: 'deployable', url: 'https://inventory.example/hardware/' + id});
const page = (items, nextOffset = -1) => ({items, nextOffset});

(async () => {
  const system = '/usr/bin/google-chrome';
  const browser = await chromium.launch({executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || (fs.existsSync(system) ? system : undefined)});

  /** Opens a page with the given scripts. `rest` maps "METHOD path" to an answer or a function of (url, body). */
  async function open(path, html, scripts, rest) {
    const tab = await browser.newPage();
    tab.setDefaultTimeout(5000);
    tab.on('pageerror', error => { throw error; });
    const requests = [];
    await tab.route('**/*', async route => {
      const request = route.request();
      const url = new URL(request.url());
      if (!url.pathname.startsWith('/jira/rest/snipeit/1.0/')) return route.fulfill({contentType: 'text/html', body: html});
      const key = request.method() + ' ' + url.pathname.slice('/jira/rest/snipeit/1.0/'.length);
      const body = request.postDataJSON();
      requests.push({key, body, query: Object.fromEntries(url.searchParams)});
      const answer = typeof rest[key] === 'function' ? await rest[key](url.searchParams, body) : rest[key];
      if (answer === undefined) return route.fulfill({status: 404, json: {error: 'No mock for ' + key}});
      if (answer === null) return route.fulfill({status: 204});
      if (answer.pdf) return route.fulfill({contentType: 'application/pdf;charset=UTF-8', body: answer.pdf});
      return route.fulfill({status: answer.error ? 409 : 200, json: answer});
    });
    await tab.goto('http://jira.test' + path);
    await tab.evaluate(() => { window.WRM = {contextPath: () => '/jira'}; window.JIRA = {Events: {}, bind() {}}; });
    await tab.addStyleTag({content: resource('css/snipeit.css')});
    for (const script of ['core', ...scripts]) await tab.addScriptTag({content: resource(`js/${script}.js`)});
    return {tab, requests, sent: key => requests.filter(request => request.key === key)};
  }

  const tests = {
    async 'panel links, unlinks, retries and ignores stale searches'() {
      const context = {projectId: 10, fields: [{...FIELD}], showReporter: true, reporter: 'Alex', showLinkedAssets: true, assetSearch: true, canLink: true, canWrite: false};
      let releaseOld;
      const old = new Promise(resolve => { releaseOld = resolve; });
      let failed = false;
      const {tab, sent} = await open('/browse/IT-1', '<div id="customfield_1-val"> snipeit_hardware_1 </div><div class="snipeit-panel" data-issue-key="IT-1"></div>', ['asset-dialog', 'issue-panel'], {
        'GET context': () => {
          if (failed) return context;
          failed = true;
          return {error: 'Try later'};
        },
        'GET reporter-assets': async query => {
          if (query.get('query') === 'old') await old;
          const tag = {old: 'IT-OLD', new: 'IT-NEW'}[query.get('query')] || 'IT-2';
          return {hardware: page([asset(2, tag)]), licenses: page([])};
        },
        'GET linked-assets': () => [{ref: 'snipeit_hardware_1', fieldId: FIELD.id, asset: asset(1, 'IT-1')}, {ref: 'snipeit_hardware_9', fieldId: FIELD.id, error: 'Gone'}],
        'PUT linked-assets': (query, body) => { context.fields[0].value = body.value; return null; }
      });
      await tab.getByText('Try later').waitFor();
      await tab.getByRole('button', {name: 'Retry'}).click();
      await tab.getByText('snipeit_hardware_9: Gone').waitFor();
      assert.equal((await tab.locator('#customfield_1-val').innerText()).trim(), 'IT-1 · Laptops, snipeit_hardware_9');
      assert.equal(await tab.getByText('Licenses').isVisible(), false);
      await tab.getByRole('button', {name: 'Link to Device'}).click();
      await tab.getByText('Linked to Device').waitFor();
      assert.deepEqual(sent('PUT linked-assets')[0].body, {fieldId: FIELD.id, value: 'snipeit_hardware_1 snipeit_hardware_2', expected: 'snipeit_hardware_1'});
      await tab.getByRole('button', {name: 'Unlink IT-1 · Laptops from Device'}).click();
      await tab.waitForFunction(() => !document.querySelector('.snipeit-status[role=alert]'));
      assert.equal(sent('PUT linked-assets')[1].body.value, 'snipeit_hardware_2');

      const search = tab.getByLabel('Search reporter’s assets');
      await search.fill('old');
      await tab.waitForTimeout(400);
      await search.fill('new');
      await tab.getByText('IT-NEW · Laptops').waitFor();
      releaseOld();
      await tab.waitForTimeout(200);
      assert.equal(await tab.getByText('IT-OLD').count(), 0);
      assert.equal(await tab.evaluate(() => window.pwned), undefined);
    },

    async 'replacing the only asset of a field asks first'() {
      const context = {projectId: 10, fields: [{...FIELD, multiple: false}], showReporter: true, reporter: 'Alex', canLink: true};
      const {tab, sent} = await open('/browse/IT-1', '<div class="snipeit-panel" data-issue-key="IT-1"></div>', ['asset-dialog', 'issue-panel'], {
        'GET context': context, 'GET reporter-assets': {hardware: page([asset(2, 'IT-2')]), licenses: page([])}, 'PUT linked-assets': null
      });
      await tab.getByRole('button', {name: 'Link to Device'}).click();
      await tab.getByRole('button', {name: 'Close'}).click();
      assert.equal(sent('PUT linked-assets').length, 0);
      await tab.getByRole('button', {name: 'Link to Device'}).click();
      await tab.getByRole('button', {name: 'Replace'}).click();
      await tab.waitForFunction(() => !document.querySelector('dialog'));
      await tab.waitForTimeout(200);
      assert.equal(sent('PUT linked-assets')[0].body.value, 'snipeit_hardware_2');
    },

    async 'details send only what changed and report partial failures'() {
      const license = {ref: 'snipeit_licenses_5', type: 'licenses', title: 'Office', url: 'https://inventory.example/licenses/5'};
      const path = 'assets/snipeit_licenses_5';
      const {tab, sent} = await open('/plugins/servlet/snipeit/search?projectId=10', '<div id="snipeit-search"></div>', ['asset-dialog', 'search-page'], {
        'GET context': {projectId: 10, fields: [FIELD], assetSearch: true, canWrite: true},
        'GET assets': page([license]),
        ['GET ' + path]: {summary: license, fields: [{label: 'Notes', value: NASTY}]},
        [`GET ${path}/edit`]: [{key: 'name', label: 'Name', type: 'text', value: 'Office', choices: []}, {key: 'tier', label: 'Tier', type: 'checkbox', value: 'A,B', choices: ['A', 'B', 'C']}],
        ['PUT ' + path]: null,
        [`GET ${path}/assignments`]: page([{id: 20, name: '', userId: 0}, {id: 21, name: 'Alex', userId: 3}, {id: 22, name: 'Laptop', userId: 0, onAsset: true}]),
        'GET options/users': page([{id: 7, name: 'Robin', email: 'r@example.com'}]),
        [`POST ${path}/assignments`]: [{id: 20, error: 'Seat changed'}]
      });
      await tab.getByRole('button', {name: 'Office'}).click();
      const dialog = tab.getByRole('dialog');
      await dialog.getByText('Edit', {exact: true}).click();
      await dialog.getByLabel('C', {exact: true}).check();
      await dialog.getByRole('button', {name: 'Save'}).click();
      await dialog.getByText('Snipe-IT updated.').waitFor();
      assert.deepEqual(sent('PUT ' + path)[0].body, {tier: ['A', 'B', 'C']});

      await dialog.getByText('Seats', {exact: true}).click();
      assert.ok(await dialog.getByLabel('Seat 22: Laptop').isDisabled());
      await dialog.getByLabel('Seat 20: Free').check();
      await dialog.getByLabel('Users').focus();
      await dialog.getByRole('button', {name: 'Robin'}).click();
      await dialog.getByRole('button', {name: 'Assign selected seats'}).click();
      await dialog.getByText('0 of 1 succeeded. Seat changed').waitFor();
      assert.deepEqual(sent(`POST ${path}/assignments`)[0].body.operations, [{id: 20, userId: 7, expectedUserId: 0}]);
      assert.equal(await tab.evaluate(() => window.pwned), undefined);
    },

    async 'only the possible one of check in and check out is offered'() {
      const path = 'assets/snipeit_hardware_1';
      let assignee = 'Alex';
      let failing = true;
      const {tab, sent} = await open('/plugins/servlet/snipeit/search?projectId=10', '<div id="snipeit-search"></div>', ['asset-dialog', 'search-page'], {
        'GET context': {projectId: 10, fields: [FIELD], assetSearch: true, canWrite: true},
        'GET assets': page([asset(1, 'IT-1')]),
        ['GET ' + path]: () => ({summary: {...asset(1, 'IT-1'), assignee}, fields: [], customized: true}),
        'GET options/users': page([{id: 7, name: 'Robin', email: 'r@example.com'}]),
        [`POST ${path}/checkin`]: () => { assignee = ''; return null; },
        [`POST ${path}/checkout`]: () => { assignee = 'Robin'; return null; },
        [`POST ${path}/handover-form`]: () => failing ? {error: 'No template'} : {pdf: '%PDF-1.7'}
      });
      await tab.getByRole('button', {name: 'IT-1 · Laptops'}).click();
      assert.equal(await tab.getByRole('tab', {name: 'Check out'}).count(), 0);
      await tab.getByRole('tab', {name: 'Check in'}).click();
      await tab.getByLabel('Note').fill('Back');
      await tab.getByRole('button', {name: 'Check in'}).click();
      await tab.getByRole('tab', {name: 'Check out'}).click();
      assert.equal(await tab.getByRole('button', {name: 'Print handover form'}).count(), 0);
      await tab.getByLabel('Give it to').focus();
      await tab.getByRole('button', {name: 'Robin'}).click();
      await tab.getByRole('button', {name: 'Check out'}).click();
      await tab.getByText('Assigned to Robin').waitFor();
      await tab.getByText('Snipe-IT updated.').waitFor();
      const print = tab.getByRole('button', {name: 'Print handover form'});
      await print.click();
      await tab.getByText('No template').waitFor();
      failing = false;
      await tab.evaluate(() => { window.open = () => { window.printed = {}; return window.printed; }; });
      await print.click();
      await tab.waitForFunction(() => String(window.printed.location).startsWith('blob:'));
      assert.deepEqual(sent(`POST ${path}/checkin`)[0].body, {note: 'Back'});
      assert.deepEqual(sent(`POST ${path}/checkout`)[0].body, {userId: 7, note: ''});
    },

    async 'a maintenance and its dispatch have their own dates'() {
      const path = 'assets/snipeit_hardware_1';
      const repairs = [];
      let sendFails = true;
      let labelFails = true;
      const {tab, sent} = await open('/plugins/servlet/snipeit/search?projectId=10', '<div id="snipeit-search"></div>', ['asset-dialog', 'search-page'], {
        'GET context': {projectId: 10, fields: [FIELD], assetSearch: true, canWrite: true},
        'GET assets': page([asset(1, 'IT-1')]),
        ['GET ' + path]: {summary: asset(1, 'IT-1'), fields: [], customized: true},
        [`GET ${path}/workshop`]: () => ({problem: 'Screen is black', types: [{id: 1, name: 'Upgrade'}, {id: 2, name: 'Repair'}], sentVia: ['Courier'], waiting: repairs.filter(row => !row.sentAt)}),
        'GET options/suppliers': page([{id: 3, name: 'Fix It'}]),
        [`GET ${path}/repairs`]: () => page(repairs),
        [`POST ${path}/repairs`]: (query, body) => { repairs.push({id: 9, problem: body.problem, date: body.date}); return {id: 9}; },
        [`POST ${path}/repairs/9/send`]: (query, body) => {
          if (sendFails) return {error: 'Busy'};
          Object.assign(repairs[0], {workshop: 'Fix It', sentAt: body.sentAt});
          return null;
        },
        [`GET ${path}/repairs/9/label`]: () => labelFails ? {error: 'No answer'} : {url: 'https://inventory.example/workshop-labels/9'}
      });
      await tab.evaluate(() => { window.open = () => { window.printed = {close() { window.closed2 = true; }}; return window.printed; }; });
      const dispatch = async () => {
        await tab.getByRole('searchbox', {name: 'Workshop'}).focus();
        await tab.getByRole('button', {name: 'Fix It'}).click();
        await tab.getByRole('searchbox', {name: 'Sent by'}).fill('Robin');
        await tab.getByRole('button', {name: 'Robin', exact: true}).click();
        await tab.getByLabel('Date sent').fill('2026-12-23');
        await tab.getByRole('button', {name: 'Send and print label'}).click();
      };
      await tab.getByRole('button', {name: 'IT-1 · Laptops'}).click();
      await tab.getByRole('tab', {name: 'Workshop'}).click();
      await tab.getByText('No maintenances yet.').waitFor();
      await tab.getByLabel('Commit date').fill('2026-12-20');
      await dispatch();
      // Recorded but not sent: the second try sends the same maintenance.
      await tab.getByText('The maintenance was added, but not sent.').waitFor();
      assert.equal(await tab.getByLabel('Problem').isVisible(), false);
      sendFails = false;
      await dispatch();
      await tab.getByText('the label did not open').waitFor();
      assert.equal(await tab.evaluate(() => window.closed2), true);
      labelFails = false;
      await tab.getByRole('button', {name: 'Print label', exact: true}).click();
      await tab.waitForFunction(() => window.printed.location === 'https://inventory.example/workshop-labels/9');
      const recorded = {typeId: 2, problem: 'Screen is black', details: null, date: '2026-12-20'};
      assert.deepEqual(sent(`POST ${path}/repairs`).map(request => request.body), [recorded]);
      assert.deepEqual(sent(`POST ${path}/repairs/9/send`)[1].body, {supplierId: 3, sentVia: 'Robin', sentAt: '2026-12-23'});

      await tab.getByRole('tab', {name: 'Maintenance'}).click();
      const shown = label => tab.getByLabel(label).filter({visible: true});
      await shown('Commit date').fill('2026-12-20');
      assert.equal(await shown('Date sent').count(), 0);
      await tab.getByRole('button', {name: 'Add maintenance'}).click();
      await tab.getByText('Maintenance added.').waitFor();
      assert.deepEqual(sent(`POST ${path}/repairs`)[1].body, recorded);
    },

    async 'a normal Snipe-IT gets maintenances but no forms or workshop'() {
      const path = 'assets/snipeit_hardware_1';
      const {tab, sent} = await open('/plugins/servlet/snipeit/search?projectId=10', '<div id="snipeit-search"></div>', ['asset-dialog', 'search-page'], {
        'GET context': {projectId: 10, fields: [FIELD], assetSearch: true, canWrite: true},
        'GET assets': page([asset(1, 'IT-1')]),
        ['GET ' + path]: {summary: {...asset(1, 'IT-1'), assignee: 'Alex'}, fields: [], customized: false},
        [`GET ${path}/workshop`]: {problem: 'Fan', types: [{id: 2, name: 'Repair'}], sentVia: [], waiting: []},
        [`GET ${path}/repairs`]: page([{id: 8, problem: 'Old', date: '2026-12-01', workshop: '', sentAt: ''}]),
        [`POST ${path}/repairs`]: {id: 9}
      });
      await tab.getByRole('button', {name: 'IT-1 · Laptops'}).click();
      await tab.getByRole('tab', {name: 'Maintenance'}).click();
      await tab.getByText('Commit date 2026-12-01', {exact: true}).waitFor();
      assert.equal(await tab.getByRole('tab', {name: 'Workshop'}).count(), 0);
      assert.equal(await tab.getByRole('button', {name: 'Print handover form'}).count(), 0);
      await tab.getByRole('button', {name: 'Add maintenance'}).click();
      await tab.getByText('Maintenance added.', {exact: true}).waitFor();
      assert.equal(sent(`POST ${path}/repairs`)[0].body.problem, 'Fan');
    },

    async 'administrators of a normal Snipe-IT learn about the customized one'() {
      let customized = false;
      const {tab} = await open('/plugins/servlet/snipeit/admin', '<div id="snipeit-admin"></div>', ['admin-page'], {
        'GET admin': {baseUrl: 'https://inventory.example/', projects: [], textFields: [], editableFields: []},
        'GET admin/edition': () => ({customized}), 'PUT admin/connection': null
      });
      const link = tab.getByRole('link', {name: 'See the customized Snipe-IT'});
      await link.waitFor();
      customized = true;
      await tab.getByRole('tab', {name: 'Connection'}).click();
      await tab.getByRole('button', {name: 'Verify and save'}).click();
      await link.waitFor({state: 'hidden'});
    },

    async 'portal picker keeps the field required and loads more'() {
      const {tab, sent} = await open('/servicedesk/customer/portal/2/create/4',
        '<div id="late"></div>', ['form-picker'], {
          'GET context': {projectId: 10, fields: [{...FIELD, value: ''}]},
          'GET assets': query => query.get('offset') === '0' ? page([asset(1, 'IT-1')], 50) : page([asset(2, 'IT-2')])
        });
      // The portal defines JIRA but renders its form late and without Jira events.
      await tab.evaluate(() => {
        document.getElementById('late').innerHTML = '<form onsubmit="return false"><textarea name="customfield_1" required></textarea><textarea name="customfield_2"></textarea></form>';
      });
      const search = tab.getByLabel('Search assets');
      await search.waitFor();
      const valid = () => tab.evaluate(() => document.forms[0].checkValidity());
      assert.equal(await valid(), false);
      await search.focus();
      await tab.getByRole('button', {name: 'Load more'}).click();
      await tab.locator('.snipeit-option', {hasText: 'IT-2'}).click();
      await tab.locator('.snipeit-option', {hasText: 'IT-1'}).click();
      const value = () => tab.evaluate(() => document.forms[0].customfield_1.value);
      assert.equal(await value(), 'snipeit_hardware_2 snipeit_hardware_1');
      assert.equal(await valid(), true);
      await tab.getByRole('button', {name: 'Remove IT-2 · Laptops'}).click();
      assert.equal(await value(), 'snipeit_hardware_1');
      assert.equal(await tab.locator('.snipeit-form-picker').count(), 1);
      assert.deepEqual(sent('GET context')[0].query, {portalId: '2', requestTypeId: '4'});
    },

    async 'editing in place on an issue uses the picker and keeps the focus'() {
      const {tab, sent} = await open('/browse/IT-1', '<div class="snipeit-panel" data-issue-key="IT-1"></div><div class="editable-field"><form id="inline"></form></div>', ['form-picker'], {
        'GET context': {projectId: 10, fields: [FIELD]}, 'GET assets': page([asset(2, 'IT-2')]), 'GET assets/snipeit_hardware_1/summary': asset(1, 'IT-1')
      });
      await tab.evaluate(() => {
        const form = document.getElementById('inline');
        form.addEventListener('focusout', event => { if (!form.contains(event.relatedTarget)) window.left = true; });
        form.innerHTML = '<textarea name="customfield_1">snipeit_hardware_1</textarea>';
        form.firstChild.focus();
      });
      await tab.getByRole('button', {name: 'Remove IT-1 · Laptops'}).waitFor();
      await tab.locator('.snipeit-option', {hasText: 'IT-2'}).click();
      assert.equal(await tab.evaluate(() => document.forms[0].customfield_1.value), 'snipeit_hardware_1 snipeit_hardware_2');
      assert.equal(await tab.evaluate(() => window.left), undefined);
      assert.deepEqual(sent('GET context')[0].query, {issueKey: 'IT-1'});
    },

    async 'administration keeps settings it does not change'() {
      const settings = {projectId: 10, enabled: true, showReporter: true, showLinkedAssets: false, assetSearch: true, portalAllAssets: false, allowWrites: true,
        writeGroups: ['it'], visibleFields: ['_snipeit_tier_2'], editableFields: ['name', '_snipeit_tier_2'], titleTemplate: '{{name}}',
        fields: [{fieldId: 'customfield_1', multiple: true, types: ['hardware'], categories: [7], requestTypes: [4], requestCategories: {4: [7]}}]};
      const {tab, sent} = await open('/plugins/servlet/snipeit/admin', '<div id="snipeit-admin"></div>', ['admin-page'], {
        'GET admin': {baseUrl: 'https://inventory.example/', projects: [{id: 10, name: 'IT'}], textFields: [{id: 'customfield_1', name: 'Device'}], editableFields: [{id: 'name', name: 'Name'}]},
        'GET admin/projects/10': {settings, requestTypes: [{id: 4, name: 'Get help'}, {id: 5, name: 'Other'}], categoryNames: {7: 'Laptops'}},
        'PUT admin/projects': null
      });
      await tab.getByRole('combobox', {name: 'Project'}).selectOption('10');
      await tab.getByRole('button', {name: 'Save project settings'}).click();
      await tab.getByText('Project settings saved.').waitFor();
      assert.deepEqual(sent('PUT admin/projects')[0].body, settings);

      // Leaving a project with unsaved changes asks first, and staying keeps them.
      assert.equal(await tab.getByText('Unsaved changes').isVisible(), false);
      await tab.getByLabel('Show linked assets on issues').check();
      await tab.getByText('Unsaved changes').waitFor();
      tab.once('dialog', dialog => dialog.dismiss());
      await tab.getByRole('combobox', {name: 'Project'}).selectOption('');
      assert.ok(await tab.getByLabel('Show linked assets on issues').isChecked());
      assert.equal(await tab.getByRole('combobox', {name: 'Project'}).inputValue(), '10');
    },

    async 'picker closes on Escape and Enter does not submit the form'() {
      const {tab} = await open('/secure/EditIssue', '<form><input name="pid" value="10"><textarea name="customfield_1"></textarea></form>', ['form-picker'], {
        'GET context': {projectId: 10, fields: [{...FIELD, multiple: false}]}, 'GET assets': page([asset(1, 'IT-1'), asset(2, 'IT-2')])
      });
      await tab.evaluate(() => {
        document.addEventListener('keydown', event => { if (event.key === 'Escape') window.escaped = true; });
        document.forms[0].addEventListener('submit', event => { event.preventDefault(); window.submitted = true; });
      });
      const search = tab.getByLabel('Search assets');
      const option = tab.locator('.snipeit-option', {hasText: 'IT-2'});
      await search.focus();
      await option.waitFor();
      await search.press('Enter');
      await search.press('Escape');
      assert.equal(await option.isVisible(), false);
      assert.deepEqual(await tab.evaluate(() => [window.escaped, window.submitted]), [undefined, undefined]);
      await search.press('ArrowDown');
      await tab.waitForTimeout(200);
      await search.press('ArrowDown');
      await tab.keyboard.press('ArrowDown');
      await tab.keyboard.press('Enter');
      assert.equal(await tab.evaluate(() => document.forms[0].customfield_1.value), 'snipeit_hardware_2');
      assert.equal(await option.isVisible(), false);
    }
  };

  let failures = 0;
  for (const [name, test] of Object.entries(tests)) {
    try {
      await test();
      console.log('ok   ' + name);
    } catch (error) {
      failures++;
      console.log(`FAIL ${name}\n${error.stack}`);
    }
  }
  await browser.close();
  process.exit(failures ? 1 : 0);
})();
