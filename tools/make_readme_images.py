#!/usr/bin/env python3
"""Складає зображення для README з того, що намалював ReadmeTest. Потрібен Pillow.

  ./gradlew :app:testDebugUnitTest --tests '*ReadmeTest*'
  python3 tools/make_readme_images.py
"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
SHOTS, OUT = os.path.join(ROOT, 'app/build/shots/readme'), os.path.join(ROOT, 'docs/images')
WIDGETS = ('clock', 'weather', 'wclock', 'v2', 'classic', 'outline', 'yellow', 'dynamic', 'dark')
SCREENS = ('main', 'config', 'details')
SIZE, PAD, SCALE = (720, 440), 24, 2                     # PAD — шпалери довкола віджета


def wallpaper(size):
    """Власний градієнт замість чужих шпалер."""
    ramp = Image.linear_gradient('L')
    mask = Image.blend(ramp.resize(size), ramp.rotate(90).resize(size), .5)
    return Image.composite(Image.new('RGB', size, '#6A7FA6'), Image.new('RGB', size, '#22344F'), mask).convert('RGBA')


def rounded(image, radius):
    big = Image.new('L', (image.width * SCALE, image.height * SCALE))
    ImageDraw.Draw(big).rounded_rectangle((0, 0, big.width - 1, big.height - 1), radius * SCALE, fill=255)
    image.putalpha(big.resize(image.size, Image.LANCZOS))
    return image


def shot(name):
    return Image.open(os.path.join(SHOTS, name + '.png')).convert('RGBA')


def save(image, name):
    image.save(os.path.join(OUT, name + '.png'), optimize=True)


os.makedirs(OUT, exist_ok=True)
for name in WIDGETS:
    widget, tile = shot(name), wallpaper(SIZE)
    width = SIZE[0] - 2 * PAD
    widget = widget.resize((width, widget.height * width // widget.width), Image.LANCZOS)
    tile.alpha_composite(widget, (PAD, (SIZE[1] - widget.height) // 2))
    save(rounded(tile, 40), name)
for name in SCREENS:
    screen = shot(name)
    save(rounded(screen.resize((720, screen.height * 720 // screen.width), Image.LANCZOS), 40), name)
