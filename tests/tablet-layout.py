"""Run #56 on a Chinese Android emulator with HyperDuo installed and tab labels enabled.

Example: python tests/tablet-layout.py --serial emulator-5580
The test restores the emulator's display overrides and leaves module preferences alone.
"""
import argparse
import re
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET


def check_layout(serial):
    def shell(*args):
        return subprocess.check_output(
            ['adb', '-s', serial, 'shell', *args], timeout=40, encoding='utf-8')

    if shell('getprop', 'ro.kernel.qemu').strip() != '1':
        raise RuntimeError('Display resizing requires an emulator')

    def override(key):
        match = re.search(r'Override \w+: ([0-9x]+)', shell('wm', key))
        return match[1] if match else 'reset'

    dump = f'/data/local/tmp/hyperduo-{uuid.uuid4().hex}.xml'

    def screen(*labels, size=None):
        for _ in range(4):
            time.sleep(0.7)
            if 'dumped to' not in shell('uiautomator', 'dump', dump):
                continue
            tree = ET.fromstring(shell('cat', dump))
            if size and not any(node.get('bounds') == f'[0,0][{size}]' for node in tree):
                continue  # A configuration change can leave the old window visible briefly.
            bounds = {}
            for node in tree.iter('node'):
                if node.get('package') != 'io.github.yixing233.hyperduo':
                    continue
                label = node.get('text') or node.get('content-desc')
                if label:
                    box = tuple(map(int, re.findall(r'-?\d+', node.get('bounds'))))
                    # The bottom tab and the title can share the same name.
                    if label not in bounds or box[1] > bounds[label][1]:
                        bounds[label] = box
            if all(label in bounds for label in labels):
                return bounds
        raise AssertionError(f'Expected {labels} on {serial}')

    def tap(box):
        x, y, right, bottom = box
        shell('input', 'tap', str((x + right) // 2), str((y + bottom) // 2))

    def columns(ui, left, right):
        assert ui[left][2] < ui[right][0], (left, ui[left], right, ui[right])

    def stacked(ui, first, second):
        assert ui[first][3] < ui[second][1], (first, ui[first], second, ui[second])

    def compact_editor(width, height):
        shell('wm', 'size', f'{width}x{height}')
        compact = screen('图标整体尺寸', '正常', size=f'{width},{height}')
        assert '状态栏预览' not in compact and '返回列表' not in compact

    size, density = override('size'), override('density')
    try:
        shell('wm', 'density', '160')
        shell('wm', 'size', '1280x800')
        shell('am', 'start', '-W', '-n', 'io.github.yixing233.hyperduo/.ui.MainActivity')
        tap(screen('首页')['首页'])
        home = screen('启用三合一图标', '组件排序', '组件')
        columns(home, '启用三合一图标', '组件排序')
        shell('wm', 'size', '800x1280')
        portrait = screen('启用三合一图标', '组件排序', size='800,1280')
        stacked(portrait, '启用三合一图标', '组件排序')
        shell('wm', 'size', '1280x800')
        tap(screen('组件', size='1280,800')['组件'])
        parts = screen('状态栏预览', '图标尺寸与位置')
        columns(parts, '状态栏预览', '图标尺寸与位置')
        tap(parts['图标尺寸与位置'])
        detail = screen('返回列表', '图标整体尺寸', '正常')
        columns(detail, '正常', '图标整体尺寸')
        compact_editor(800, 1280)
        compact_editor(960, 960)
        compact_editor(795, 600)
        shell('wm', 'size', '1280x800')
        columns(screen('返回列表', '图标整体尺寸', '正常', size='1280,800'), '正常', '图标整体尺寸')
        shell('input', 'keyevent', 'BACK')
        tap(screen('整体外观', '图标尺寸与位置')['图标尺寸与位置'])
        tap(screen('返回列表')['返回列表'])
        tap(screen('整体外观', '关于')['关于'])
        columns(screen('系统版本', '调试日志'), '系统版本', '调试日志')
        shell('wm', 'size', '960x1440')
        stacked(screen('系统版本', '调试日志', size='960,1440'), '系统版本', '调试日志')
        print('PASS: landscape panes, portrait pages, square and narrow sheets, editor state and back')
    finally:
        shell('wm', 'size', size)
        shell('wm', 'density', density)
        shell('rm', '-f', dump)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    check_layout(parser.parse_args().serial)
