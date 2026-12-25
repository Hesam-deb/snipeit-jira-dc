#!/usr/bin/env python3
"""Check a built JAR for mistakes that only show up when Jira loads it.

Usage: python3 tools/check-plugin-package.py target/snipeit-jira-dc-1.1.0.jar
"""
import sys
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

with zipfile.ZipFile(sys.argv[1]) as jar:
    lines = jar.read('META-INF/MANIFEST.MF').decode().replace('\r\n', '\n').replace('\n ', '').splitlines()
    manifest = dict(line.split(': ', 1) for line in lines if ': ' in line)
    imports = {c.split(';', 1)[0]: c for c in manifest['Import-Package'].split(',')}
    for p in ['com.atlassian.jira.issue', 'com.atlassian.beehive', 'jakarta.servlet.http']:
        assert p in imports and 'resolution:=optional' not in imports[p], 'Required host dependency was hidden: ' + p
    for p in [p for p in imports if p.startswith('com.atlassian.servicedesk.api')]:
        assert 'resolution:=optional' in imports[p], 'JSM dependency must remain optional: ' + p
    descriptor = ET.fromstring(jar.read('atlassian-plugin.xml'))
    assert descriptor.get('key') == manifest['Atlassian-Plugin-Key'] == 'io.github.snipeit.snipeit-jira-dc'
    assert descriptor.find('plugin-info/version').text == manifest['Bundle-Version']
    # Bnd scans bytecode, not XML class attributes. Descriptor-only classes need explicit imports.
    for element in descriptor.iter():
        name = element.get('class')
        if not name or name.replace('.', '/') + '.class' in jar.namelist():
            continue
        package = name.rsplit('.', 1)[0]
        assert package in imports, 'Missing import for descriptor class: ' + name
        assert 'resolution:=optional' not in imports[package], 'Descriptor class dependency must be mandatory: ' + name
    context = ET.fromstring(jar.read('META-INF/spring/plugin-context.xml'))
    assert context.tag == '{http://www.springframework.org/schema/beans}beans'
    source = Path('src/main/resources')
    packaged = {n for n in jar.namelist() if n.startswith(('js/', 'css/', 'templates/')) and n.endswith(('.js', '.css', '.vm')) and '-min.' not in n}
    assert packaged == {str(f.relative_to(source)) for d in ('js', 'css', 'templates') for f in (source / d).iterdir()}, 'Stale or missing resources'
    for resource in packaged:
        assert jar.read(resource) == (source / resource).read_bytes(), 'Outdated resource: ' + resource
    assert 'com/github/mustachejava/DefaultMustacheFactory.class' in jar.namelist()
    assert not any(n.startswith(('org/mockito/', 'org/junit/', 'org/apache/lucene/', 'org/springframework/')) for n in jar.namelist())
    print('Package checks passed for version ' + manifest['Bundle-Version'])
