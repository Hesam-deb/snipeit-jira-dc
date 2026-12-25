/* Shared building blocks. Remote data only ever becomes text nodes, never HTML. */
(function () {
  'use strict';

  const REST = WRM.contextPath() + '/rest/snipeit/1.0/';
  const LOZENGES = {deployed: 'current', deployable: 'success', pending: 'moved', undeployable: 'error', archived: 'error'};

  /** el('a', {href: '…'}, 'text', childNode). Functions and booleans are set as properties. */
  function el(tag, attributes, ...children) {
    const node = document.createElement(tag);
    Object.entries(attributes || {}).forEach(([name, value]) => {
      if (typeof value === 'string') node.setAttribute(name, value);
      else node[name] = value;
    });
    node.append(...children.filter(child => child !== null && child !== undefined));
    return node;
  }

  /** `params` holds where the user is (issueKey, projectId or portal request) plus query parameters. */
  async function request(method, path, params, body) {
    const url = new URL(REST + path, window.location.origin);
    Object.entries(params || {}).forEach(([name, value]) => {
      if (value !== undefined && value !== null) url.searchParams.set(name, value);
    });
    const response = await fetch(url, {
      method,
      credentials: 'same-origin',
      headers: {'Accept': 'application/json, application/pdf', 'Content-Type': 'application/json', 'X-Atlassian-Token': 'no-check'},
      body: body === undefined ? undefined : JSON.stringify(body)
    });
    if (response.ok && (response.headers.get('Content-Type') || '').startsWith('application/pdf')) return response.blob();
    const text = await response.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch (e) {
      // Login pages and proxies answer with HTML; handled below.
    }
    if (!response.ok || (text && data === null)) {
      throw new Error((data && (data.error || data.message)) || 'The request failed. Reload the page and try again.');
    }
    return data;
  }

  /** Shows one message per container; a new one replaces the last. */
  function status(container, text, isError) {
    container.querySelectorAll(':scope > .snipeit-status').forEach(node => node.remove());
    if (text) {
      container.append(el('p', {class: 'snipeit-status' + (isError ? ' snipeit-error' : ''), role: isError ? 'alert' : 'status'}, text));
    }
  }

  /** A button that is disabled while its action runs and reports failures in the nearest section. */
  function button(label, action, className) {
    const node = el('button', {type: 'button', class: 'aui-button ' + (className || '')}, label);
    node.addEventListener('click', async () => {
      const container = node.closest('[data-snipeit-messages]') || node.parentElement;
      node.disabled = true;
      status(container);
      try {
        await action();
      } catch (e) {
        status(container, e.message, true);
      } finally {
        node.disabled = false;
      }
    });
    return node;
  }

  function labelled(label, input) {
    const checkbox = input.type === 'checkbox';
    return el('label', {class: checkbox ? 'snipeit-check' : 'snipeit-control'}, ...(checkbox ? [input, label] : [el('span', {}, label), input]));
  }

  function select(options, value) {
    const node = el('select', {class: 'select'}, ...options.map(option => el('option', {value: String(option.id)}, option.name)));
    if (value !== undefined && value !== null) node.value = String(value);
    return node;
  }

  function capitalize(text) {
    return text.charAt(0).toUpperCase() + text.slice(1);
  }

  let tabSets = 0;

  /** Tabs from {title: build(panel)}; null entries are left out. A tab's content is built when it is first shown. */
  function tabs(label, builders, selected) {
    const prefix = 'snipeit-tabs-' + ++tabSets + '-';
    const titles = Object.keys(builders).filter(title => builders[title]);
    const panels = titles.map((title, i) => el('div', {id: prefix + 'panel' + i, class: 'snipeit-tabpanel', role: 'tabpanel', 'aria-labelledby': prefix + i}));
    const handles = titles.map((title, i) => el('button', {type: 'button', id: prefix + i, role: 'tab', 'aria-controls': prefix + 'panel' + i, onclick: () => show(i)}, title));
    const list = el('div', {class: 'snipeit-tabs', role: 'tablist', 'aria-label': label}, ...handles);
    let current;

    function show(index) {
      current = index;
      handles.forEach((handle, i) => {
        handle.setAttribute('aria-selected', String(i === index));
        handle.tabIndex = i === index ? 0 : -1;
        panels[i].hidden = i !== index;
      });
      if (!panels[index].hasChildNodes()) builders[titles[index]](panels[index]);
    }

    list.addEventListener('keydown', event => {
      const step = {ArrowRight: 1, ArrowLeft: -1}[event.key];
      if (!step) return;
      event.preventDefault();
      show((current + step + titles.length) % titles.length);
      handles[current].focus();
    });
    show(Math.max(0, titles.indexOf(selected)));
    return {element: el('div', {}, list, ...panels), focus: () => handles[current].focus()};
  }

  /** A list with "Load more", or a table when `columns` are given. Answers to superseded requests are dropped. */
  function pagedList(load, renderItem, emptyText, columns) {
    const items = el(columns ? 'tbody' : 'div', {});
    const view = columns
      ? el('table', {class: 'aui snipeit-table'}, el('thead', {}, el('tr', {}, ...columns.map(name => el('th', {scope: 'col'}, name)))), items)
      : items;
    const footer = el('div', {});
    const element = el('div', {}, view, footer);
    let generation = 0;
    view.hidden = true;

    async function show(offset) {
      const current = ++generation;
      footer.replaceChildren(el('p', {class: 'snipeit-status', role: 'status'}, 'Loading…'));
      try {
        const page = await load(offset);
        if (current !== generation) return;
        // Earlier results stay until the new ones are here, so the list does not flicker while typing.
        if (offset === 0) items.replaceChildren();
        items.append(...page.items.map(renderItem));
        view.hidden = !items.hasChildNodes();
        footer.replaceChildren();
        if (page.nextOffset >= 0) footer.append(button('Load more', () => show(page.nextOffset), 'aui-button-link'));
        else if (view.hidden) status(footer, emptyText);
      } catch (e) {
        if (current !== generation) return;
        if (offset === 0) items.replaceChildren();
        view.hidden = !items.hasChildNodes();
        footer.replaceChildren(button('Retry', () => show(offset)));
        status(footer, e.message, true);
      }
    }

    return {element, reload: () => show(0)};
  }

  function searchInput(onSearch, placeholder) {
    let timer;
    const input = el('input', {type: 'search', class: 'text', autocomplete: 'off', placeholder: placeholder || 'Type to search'});
    input.addEventListener('input', () => {
      clearTimeout(timer);
      timer = setTimeout(onSearch, 300);
    });
    return input;
  }

  /**
   * Search and select. Results open with the search box and close on Escape or a click elsewhere. load(query, offset)
   * returns a page and choice(item) turns an item into {id, name, detail}; `selected` holds the initial choices.
   */
  function picker({label, multiple, selected, load, choice, onChange, controls}) {
    const chosen = new Map((selected || []).map(item => [String(item.id), item]));
    const chips = el('div', {class: 'snipeit-chips'});
    const results = pagedList(offset => load(input.value, offset), item => {
      const option = choice(item);
      const id = String(option.id);
      return el('button', {type: 'button', class: 'snipeit-option', 'data-id': id, 'aria-pressed': String(chosen.has(id)), onclick: () => {
        const remove = chosen.has(id);
        if (!multiple) chosen.clear();
        if (remove) chosen.delete(id);
        else chosen.set(id, option);
        if (!multiple) {
          input.value = '';
          close(true);
        }
        update();
      }}, el('span', {}, option.name), option.detail ? el('small', {}, option.detail) : null);
    }, 'Nothing found.');
    const list = results.element;
    list.className = 'snipeit-results';
    list.hidden = true;
    const input = searchInput(search);
    const element = el('div', {class: 'snipeit-picker'}, el('div', {class: 'snipeit-row'}, controls, labelled(label, input)), list, chips);
    let refocusing = false;

    // A click, not a blur: closing on blur would move the button being clicked.
    const clickedElsewhere = event => {
      if (!element.contains(event.target)) close();
    };

    function search() {
      list.hidden = false;
      document.addEventListener('click', clickedElsewhere, true);
      results.reload();
    }

    function close(refocus) {
      list.hidden = true;
      document.removeEventListener('click', clickedElsewhere, true);
      if (!refocus) return;
      refocusing = true;
      input.focus();
      refocusing = false;
    }

    input.addEventListener('focus', () => {
      if (list.hidden && !refocusing) search();
    });
    element.addEventListener('keydown', event => {
      if (event.key === 'Escape' && !list.hidden) {
        // Only the results close, not the dialog around them.
        event.preventDefault();
        event.stopPropagation();
        close(true);
      } else if (event.key === 'Enter' && event.target === input) {
        event.preventDefault(); // would submit the Jira form
      } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        const stops = [input, ...list.querySelectorAll('button')];
        const at = stops.indexOf(event.target);
        if (at < 0) return;
        event.preventDefault();
        if (list.hidden) search();
        else (stops[at + (event.key === 'ArrowDown' ? 1 : -1)] || event.target).focus();
      }
    });

    function draw() {
      chips.replaceChildren(...Array.from(chosen, ([id, item]) => el('span', {class: 'snipeit-chip'}, item.name,
        el('button', {type: 'button', 'aria-label': 'Remove ' + item.name, onclick: () => {
          chosen.delete(id);
          update();
        }}, '×'))));
      list.querySelectorAll('.snipeit-option').forEach(option => option.setAttribute('aria-pressed', String(chosen.has(option.dataset.id))));
    }

    function update() {
      draw();
      if (onChange) onChange(Array.from(chosen.values()));
    }

    draw();
    return {
      element,
      input,
      search,
      values: () => Array.from(chosen.values()),
      clear() {
        chosen.clear();
        draw();
      },
      rename(id, name) {
        if (chosen.has(id)) chosen.get(id).name = name;
        draw();
      }
    };
  }

  /** Picker over a Snipe-IT list such as users or categories. */
  function optionPicker(path, params, options) {
    return picker(Object.assign({
      load: (query, offset) => request('GET', path, Object.assign({query, offset}, params)),
      choice: option => ({id: option.id, name: option.name, detail: option.email, field: option.field})
    }, options));
  }

  function assetLabel(asset) {
    return asset.type === 'hardware' && asset.assetTag ? [asset.assetTag, asset.category].filter(Boolean).join(' · ') : asset.title;
  }

  function lozenge(asset) {
    return asset.status ? el('span', {class: 'aui-lozenge aui-lozenge-' + (LOZENGES[asset.statusMeta] || 'default')}, asset.status) : null;
  }

  /** What the label leaves out: name, manufacturer and model. */
  function assetFacts(asset) {
    const label = assetLabel(asset);
    return [asset.title === label ? null : asset.title, [asset.manufacturer, asset.modelNumber].filter(Boolean).join(' ')].filter(Boolean).join(' · ');
  }

  /** One asset in a list. `actions` are placed below its details. */
  function assetRow(asset, open, ...actions) {
    const facts = assetFacts(asset);
    const shown = actions.filter(Boolean);
    return el('div', {class: 'snipeit-asset', 'data-snipeit-messages': ''},
      el('div', {class: 'snipeit-asset-title'}, button(assetLabel(asset), open, 'aui-button-link'), lozenge(asset)),
      facts ? el('div', {class: 'snipeit-facts'}, facts) : null,
      shown.length ? el('div', {class: 'snipeit-actions'}, ...shown) : null);
  }

  /** Calls back now and after content is added. Dialogs and the portal render late, and the portal fires no Jira events. */
  function onContent(callback) {
    let scheduled = false;
    callback();
    new MutationObserver(() => {
      if (scheduled) return;
      scheduled = true;
      setTimeout(() => {
        scheduled = false;
        callback();
      }, 200);
    }).observe(document.body, {childList: true, subtree: true});
  }

  function ready(callback) {
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', callback);
    else callback();
  }

  window.SnipeIT = {
    TYPES: ['hardware', 'licenses', 'accessories', 'consumables'],
    el, request, status, button, labelled, select, capitalize, tabs, pagedList, searchInput, picker, optionPicker,
    assetLabel, assetFacts, assetRow, lozenge, onContent, ready,
    pageUrl: page => WRM.contextPath() + '/plugins/servlet/snipeit/' + page,
    issueUrl: key => WRM.contextPath() + '/browse/' + encodeURIComponent(key),
    refs: value => (value || '').split(/[\s,]+/).filter(Boolean)
  };
}());
