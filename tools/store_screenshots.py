"""Store screenshots: a raw capture of the app, set in a drawn phone under a line of text.

    python tools/store_screenshots.py <raw dir> <out dir> [--style logo|gold|navy|green|light]

Reads <raw dir>/<name>.png for every entry of SHOTS that has one and writes <out dir>/<n>.png,
numbered in the order of the table, which is the order a store shows them in.

Nothing here is a mock-up: the screen inside the frame is the capture, scaled and untouched, so an
image cannot promise what the build does not do. The frame is drawn, not a photograph of anybody's
phone, and the text is set in the Noto Sans the app already ships, so the images carry no asset the
repository does not have the right to.
"""
import argparse
import os

from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FONTS = os.path.join(ROOT, 'core', 'src', 'main', 'res', 'font')
BOLD = os.path.join(FONTS, 'noto_sans_bold.ttf')
REGULAR = os.path.join(FONTS, 'noto_sans_regular.ttf')

W, H = 1080, 2340
BAND = 400  # the height kept for the text, above the phone

# (raw capture, title, line under it)
SHOTS = [
    ('clock', 'A chess clock, and nothing in the way', 'Two big halves. Tap yours.'),
    ('modes', 'Every way to count time', 'Fischer, Bronstein, delay, byoyomi, hourglass…'),
    ('presets', 'Your time controls, one tap away', 'Blitz, rapid, classical, or your own'),
    ('arbiter', 'An arbiter at the table', 'Correct the clocks, add time, record the result'),
    ('behavior', 'It behaves the way you play', 'What a press does, and what happens at zero'),
    ('audio', 'Hear the clock', 'Warnings, a spoken countdown, a ticking clock'),
    ('interface', 'Make it yours', 'Light, dark or black. Colours, fonts, sizes'),
    ('notebook', 'A notebook beside the board', 'Text, drawings, photos, and the scoreboard'),
    ('omni', 'More than two players', 'Rounds, turns and phases, for any game'),
    ('tools', 'The rest of the table', 'Dice, rules, a scoreboard, and more'),
]

# The launcher icon's two colours (launcher_colors.xml): the dark every build shares, and Complete's gold.
LOGO_DARK, LOGO_GOLD = (29, 32, 40), (240, 184, 31)

STYLES = {
    #        top,           bottom,        title,           line,            bezel
    'logo': (LOGO_DARK, (44, 48, 60), LOGO_GOLD, (232, 234, 240), (70, 76, 92)),
    'gold': (LOGO_GOLD, (226, 164, 20), LOGO_DARK, (58, 50, 24), LOGO_DARK),
    'navy': ((40, 53, 96), (74, 91, 140), (255, 255, 255), (214, 221, 245), (22, 24, 32)),
    'green': ((46, 125, 50), (76, 175, 80), (255, 255, 255), (226, 245, 227), (22, 24, 32)),
    'light': ((246, 244, 252), (224, 228, 246), (33, 37, 58), (84, 92, 122), (22, 24, 32)),
}


def background(top, bottom):
    img = Image.new('RGB', (W, H))
    px = ImageDraw.Draw(img)
    for y in range(H):
        t = y / (H - 1)
        px.line([(0, y), (W, y)], fill=tuple(round(a + (b - a) * t) for a, b in zip(top, bottom)))
    return img


def fitted(draw, text, path, size, width):
    """The font at [size], or smaller until [text] fits in [width]."""
    while True:
        font = ImageFont.truetype(path, size)
        if draw.textlength(text, font=font) <= width or size <= 24:
            return font
        size -= 2


def wrapped(draw, text, font, width):
    lines, line = [], ''
    for word in text.split():
        trial = (line + ' ' + word).strip()
        if draw.textlength(trial, font=font) <= width or not line:
            line = trial
        else:
            lines.append(line)
            line = word
    return lines + [line]


def compose(raw, title, line, style):
    top, bottom, title_colour, line_colour, bezel_colour = STYLES[style]
    img = background(top, bottom)
    draw = ImageDraw.Draw(img)

    # The text, centred, in the top band.
    title_font = ImageFont.truetype(BOLD, 68)
    title_lines = wrapped(draw, title, title_font, W - 140)
    # Centred in a band of one height, so the phone sits at the same place in every image.
    y = (BAND - (84 * len(title_lines) + 68)) // 2
    for text in title_lines:
        draw.text((W / 2, y), text, font=title_font, fill=title_colour, anchor='ma')
        y += 84
    line_font = fitted(draw, line, REGULAR, 38, W - 140)
    draw.text((W / 2, y + 12), line, font=line_font, fill=line_colour, anchor='ma')

    # The phone: the capture scaled to what is left, in a drawn bezel that runs off the bottom edge.
    shot = Image.open(raw).convert('RGB')
    bezel, radius = 18, 40
    screen_w = 800
    screen_h = round(shot.height * screen_w / shot.width)
    shot = shot.resize((screen_w, screen_h), Image.LANCZOS)
    left = (W - screen_w) // 2
    phone_top = BAND

    shadow = Image.new('RGBA', (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        (left - bezel + 6, phone_top + 14, left + screen_w + bezel + 6, phone_top + screen_h + 2 * bezel + 14),
        radius + bezel, fill=(0, 0, 0, 70))
    img.paste(shadow, (0, 0), shadow)
    draw.rounded_rectangle(
        (left - bezel, phone_top, left + screen_w + bezel, phone_top + screen_h + 2 * bezel),
        radius + bezel, fill=bezel_colour)
    mask = Image.new('L', (screen_w, screen_h), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, screen_w, screen_h), radius, fill=255)
    img.paste(shot, (left, phone_top + bezel), mask)
    return img


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('raw')
    parser.add_argument('out')
    parser.add_argument('--style', default='logo', choices=sorted(STYLES))
    args = parser.parse_args()
    os.makedirs(args.out, exist_ok=True)
    n = 0
    for name, title, line in SHOTS:
        raw = os.path.join(args.raw, name + '.png')
        if not os.path.exists(raw):
            print('missing', raw)
            continue
        n += 1
        compose(raw, title, line, args.style).save(os.path.join(args.out, f'{n}.png'), optimize=True)
        print(n, name)


if __name__ == '__main__':
    main()
