#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 Google Material Symbols 的 SVG 转成 Android VectorDrawable。

为什么需要转换：
  · Material Symbols 的 SVG 是 `viewBox="0 -960 960 960"` + 单一填充 path，
    而现有图标（Phosphor）是 256 视口 + 描边路径，两者不能直接混用。
  · Android VectorDrawable 支持 fillColor，所以填充路径可以直接映射。

保持不变的东西（用户明确要求「布局和大小不变」）：
  · width/height 仍是 24dp —— 与原来完全一致，Icon(modifier.size(N)) 不受影响
  · 文件名不变 —— R.drawable.ic_ph_* 的引用全部照旧，不用改任何 Kotlin 代码
  · 图标内的 24dp 画布不变，所以各处的 Modifier.size(14.dp) 等也无需调整

只换视觉：描边风格 → Google Material Symbols 的填充风格。
"""
import os
import re
import sys

SRC = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'icons-src')
DST = os.path.join(
    os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
    'app', 'src', 'main', 'res', 'drawable',
)

# 项目内现有图标名 -> Material Symbols 名
MAPPING = {
    'ic_ph_arrow_left': 'arrow_back',
    'ic_ph_calendar_dots': 'calendar_month',
    'ic_ph_camera': 'photo_camera',
    'ic_ph_caret_left': 'chevron_left',
    'ic_ph_caret_right': 'chevron_right',
    'ic_ph_check': 'check',
    'ic_ph_dots_three_vertical': 'more_vert',
    'ic_ph_gear_six': 'settings',
    'ic_ph_image': 'image',
    'ic_ph_list_dashes': 'view_agenda',
    'ic_ph_magnifying_glass': 'search',
    'ic_ph_microphone': 'mic',
    'ic_ph_pencil_simple': 'edit',
    'ic_ph_push_pin': 'keep',
    'ic_ph_share_network': 'share',
    'ic_ph_shuffle': 'shuffle',
    'ic_ph_smiley': 'mood',
    'ic_ph_trash': 'delete',
    'ic_ph_x': 'close',
}

TEMPLATE = '''<?xml version="1.0" encoding="utf-8"?>
<!--
  Google Material Symbols Outlined — https://fonts.google.com/icons
  符号名：{symbol}
  许可：Apache License 2.0

  由 tools/convert-icons.py 从官方 SVG 转换而来。
  尺寸保持 24dp，与替换前的图标一致，布局与各处 Modifier.size() 无需改动。

  关于那个 group：官方 SVG 的 viewBox 是 "0 -960 960 960"，即 Y 轴起点在 -960，
  路径坐标因此是负的（实测 -880 ~ 920）。Android VectorDrawable 的视口从 0 开始，
  直接照搬会让图标整体跑到画布上方、一半被裁掉。
  所以外面套一层 group 整体下移 960，把坐标系对齐回 0~960。
-->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="960"
    android:viewportHeight="960">
    <group android:translateY="960">
        <path
            android:pathData="{path}"
            android:fillColor="#FF000000" />
    </group>
</vector>
'''


def extract_path(svg_text):
    """取出 <path d="..."> 的 d 属性。"""
    m = re.search(r'<path[^>]*\sd="([^"]+)"', svg_text)
    if not m:
        raise ValueError('SVG 里没找到 path')
    return m.group(1).strip()


def main():
    if not os.path.isdir(SRC):
        print(f'[FAIL] 源目录不存在：{SRC}')
        return 1

    ok, fail = 0, []
    for drawable_name, symbol in MAPPING.items():
        src_path = os.path.join(SRC, f'{symbol}.svg')
        if not os.path.exists(src_path):
            fail.append((drawable_name, symbol, 'SVG 缺失'))
            continue
        try:
            with open(src_path, encoding='utf-8') as f:
                path_data = extract_path(f.read())
        except Exception as e:  # noqa: BLE001
            fail.append((drawable_name, symbol, f'解析失败：{e}'))
            continue

        out_path = os.path.join(DST, f'{drawable_name}.xml')
        with open(out_path, 'w', encoding='utf-8') as f:
            f.write(TEMPLATE.format(symbol=symbol, path=path_data))
        ok += 1
        print(f'[OK]   {drawable_name:<32} <- {symbol}')

    print(f'\n转换 {ok} 个，失败 {len(fail)} 个')
    for name, symbol, reason in fail:
        print(f'  [FAIL] {name} ({symbol}): {reason}')
    return 1 if fail else 0


if __name__ == '__main__':
    sys.exit(main())
