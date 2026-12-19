import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import sharp from 'sharp';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const webRoot = path.resolve(__dirname, '..');
const repoRoot = path.resolve(webRoot, '..');

const SOURCE_ICON = path.join(repoRoot, 'android', 'app', 'src', 'main', 'ic_launcher-playstore.png');
const PUBLIC_DIR = path.join(webRoot, 'public');
const ICONS_DIR = path.join(PUBLIC_DIR, 'icons');
const SPLASH_DIR = path.join(PUBLIC_DIR, 'splash');

const SPLASH_SPECS = [
  // Modern iPhones (portrait)
  { id: 'iphone-se', dw: 375, dh: 667, dpr: 2, orientation: 'portrait' },
  { id: 'iphone-mini', dw: 375, dh: 812, dpr: 3, orientation: 'portrait' },
  { id: 'iphone-14', dw: 390, dh: 844, dpr: 3, orientation: 'portrait' },
  { id: 'iphone-15-pro', dw: 393, dh: 852, dpr: 3, orientation: 'portrait' },
  { id: 'iphone-16-pro', dw: 402, dh: 874, dpr: 3, orientation: 'portrait' },
  { id: 'iphone-14-plus', dw: 428, dh: 926, dpr: 3, orientation: 'portrait' },
  { id: 'iphone-15-pro-max', dw: 430, dh: 932, dpr: 3, orientation: 'portrait' },
  { id: 'iphone-16-pro-max', dw: 440, dh: 956, dpr: 3, orientation: 'portrait' },
  // Modern iPads (portrait + landscape)
  { id: 'ipad-mini', dw: 744, dh: 1133, dpr: 2, orientation: 'portrait' },
  { id: 'ipad-mini', dw: 744, dh: 1133, dpr: 2, orientation: 'landscape' },
  { id: 'ipad-air-11', dw: 820, dh: 1180, dpr: 2, orientation: 'portrait' },
  { id: 'ipad-air-11', dw: 820, dh: 1180, dpr: 2, orientation: 'landscape' },
  { id: 'ipad-pro-11', dw: 834, dh: 1194, dpr: 2, orientation: 'portrait' },
  { id: 'ipad-pro-11', dw: 834, dh: 1194, dpr: 2, orientation: 'landscape' },
  { id: 'ipad-pro-11-m4', dw: 834, dh: 1210, dpr: 2, orientation: 'portrait' },
  { id: 'ipad-pro-11-m4', dw: 834, dh: 1210, dpr: 2, orientation: 'landscape' },
  { id: 'ipad-pro-12-9', dw: 1024, dh: 1366, dpr: 2, orientation: 'portrait' },
  { id: 'ipad-pro-12-9', dw: 1024, dh: 1366, dpr: 2, orientation: 'landscape' },
  { id: 'ipad-pro-13-m4', dw: 1032, dh: 1376, dpr: 2, orientation: 'portrait' },
  { id: 'ipad-pro-13-m4', dw: 1032, dh: 1376, dpr: 2, orientation: 'landscape' },
];

async function createRoundedIconBuffer(size) {
  const radius = Math.round(size * 0.225);
  const maskSvg = Buffer.from(
    `<svg width="${size}" height="${size}" xmlns="http://www.w3.org/2000/svg">` +
      `<rect x="0" y="0" width="${size}" height="${size}" rx="${radius}" ry="${radius}" fill="#ffffff"/>` +
      `</svg>`
  );

  return sharp(SOURCE_ICON)
    .resize(size, size, { fit: 'cover' })
    .ensureAlpha()
    .composite([{ input: maskSvg, blend: 'dest-in' }])
    .png()
    .toBuffer();
}

async function generateIcons() {
  await fs.mkdir(ICONS_DIR, { recursive: true });

  // 1. apple-touch-icon.png (180x180, opaque — iOS applies squircle mask automatically)
  await sharp(SOURCE_ICON)
    .resize(180, 180, { fit: 'cover' })
    .flatten({ background: '#0D352C' })
    .png({ compressionLevel: 9 })
    .toFile(path.join(PUBLIC_DIR, 'apple-touch-icon.png'));

  // 2. favicon.png (32x32, rounded)
  const faviconBuf = await createRoundedIconBuffer(32);
  await fs.writeFile(path.join(PUBLIC_DIR, 'favicon.png'), faviconBuf);

  // 3. icon-192.png & icon-512.png
  await sharp(SOURCE_ICON)
    .resize(192, 192, { fit: 'cover' })
    .png({ compressionLevel: 9 })
    .toFile(path.join(ICONS_DIR, 'icon-192.png'));

  await sharp(SOURCE_ICON)
    .resize(512, 512, { fit: 'cover' })
    .png({ compressionLevel: 9 })
    .toFile(path.join(ICONS_DIR, 'icon-512.png'));

  // 4. icon-maskable-512.png (safe-zone padded artwork on matching emerald gradient)
  const bgGradientSvg = Buffer.from(
    `<svg width="512" height="512" xmlns="http://www.w3.org/2000/svg">` +
      `<defs>` +
      `<linearGradient id="g" x1="0" y1="0" x2="0" y2="1">` +
      `<stop offset="0%" stop-color="#071F19"/>` +
      `<stop offset="50%" stop-color="#0D352C"/>` +
      `<stop offset="100%" stop-color="#144D3F"/>` +
      `</linearGradient>` +
      `</defs>` +
      `<rect width="512" height="512" fill="url(#g)"/>` +
      `</svg>`
  );

  // Softly feathered inner artwork scaled to 384x384 (75% <= 80% W3C maskable safe zone)
  const innerSize = 384;
  const featherMask = Buffer.from(
    `<svg width="${innerSize}" height="${innerSize}" xmlns="http://www.w3.org/2000/svg">` +
      `<defs>` +
      `<radialGradient id="m" cx="50%" cy="50%" r="50%">` +
      `<stop offset="76%" stop-color="#ffffff" stop-opacity="1"/>` +
      `<stop offset="100%" stop-color="#ffffff" stop-opacity="0"/>` +
      `</radialGradient>` +
      `</defs>` +
      `<rect width="${innerSize}" height="${innerSize}" fill="url(#m)"/>` +
      `</svg>`
  );

  const innerArt = await sharp(SOURCE_ICON)
    .resize(innerSize, innerSize, { fit: 'cover' })
    .ensureAlpha()
    .composite([{ input: featherMask, blend: 'dest-in' }])
    .png()
    .toBuffer();

  const offset = Math.round((512 - innerSize) / 2);
  await sharp(bgGradientSvg)
    .composite([{ input: innerArt, left: offset, top: offset }])
    .png({ compressionLevel: 9 })
    .toFile(path.join(ICONS_DIR, 'icon-maskable-512.png'));
}

async function generateSplashScreens() {
  await fs.mkdir(SPLASH_DIR, { recursive: true });

  const themes = [
    {
      key: 'light',
      bgTop: '#F6FAF8',
      bgBottom: '#EAF3EE',
      titleColor: '#0F6B56',
      subtitleColor: '#3E4E48',
      glowColor: 'rgba(15, 107, 86, 0.08)',
      shadowColor: 'rgba(15, 107, 86, 0.18)',
    },
    {
      key: 'dark',
      bgTop: '#0F1513',
      bgBottom: '#0A100E',
      titleColor: '#6CD9BC',
      subtitleColor: '#9FB0A9',
      glowColor: 'rgba(108, 217, 188, 0.10)',
      shadowColor: 'rgba(0, 0, 0, 0.45)',
    },
  ];

  // Cache resized rounded icons by pixel size to speed up generation
  const iconCache = new Map();
  async function getRoundedIcon(size) {
    if (!iconCache.has(size)) {
      iconCache.set(size, await createRoundedIconBuffer(size));
    }
    return iconCache.get(size);
  }

  let generated = 0;

  for (const spec of SPLASH_SPECS) {
    const pxW = (spec.orientation === 'portrait' ? spec.dw : spec.dh) * spec.dpr;
    const pxH = (spec.orientation === 'portrait' ? spec.dh : spec.dw) * spec.dpr;
    const minSide = Math.min(pxW, pxH);

    // Proportional icon size (~22% of shortest edge, clamped for iPad elegance)
    const iconSize = Math.round(Math.min(Math.max(minSide * 0.22, 168), 320));
    const iconRadius = Math.round(iconSize * 0.225);
    const iconLeft = Math.round((pxW - iconSize) / 2);
    const iconTop = Math.round(pxH * 0.44 - iconSize / 2);

    const titleFontSize = Math.round(iconSize * 0.24);
    const titleY = iconTop + iconSize + Math.round(iconSize * 0.36);

    const iconBuf = await getRoundedIcon(iconSize);

    for (const theme of themes) {
      const filename = `${spec.id}-${spec.orientation}-${theme.key}.png`;
      const outPath = path.join(SPLASH_DIR, filename);

      const bgSvg = Buffer.from(
        `<svg width="${pxW}" height="${pxH}" xmlns="http://www.w3.org/2000/svg">` +
          `<defs>` +
          `<linearGradient id="bg" x1="0" y1="0" x2="0" y2="1">` +
          `<stop offset="0%" stop-color="${theme.bgTop}"/>` +
          `<stop offset="100%" stop-color="${theme.bgBottom}"/>` +
          `</linearGradient>` +
          `<radialGradient id="halo" cx="50%" cy="44%" r="36%">` +
          `<stop offset="0%" stop-color="${theme.glowColor}"/>` +
          `<stop offset="100%" stop-color="transparent"/>` +
          `</radialGradient>` +
          `<filter id="shadow" x="-20%" y="-20%" width="140%" height="140%">` +
          `<feDropShadow dx="0" dy="${Math.round(iconSize * 0.06)}" stdDeviation="${Math.round(iconSize * 0.08)}" flood-color="${theme.shadowColor}"/>` +
          `</filter>` +
          `</defs>` +
          `<rect width="${pxW}" height="${pxH}" fill="url(#bg)"/>` +
          `<rect width="${pxW}" height="${pxH}" fill="url(#halo)"/>` +
          `<rect x="${iconLeft}" y="${iconTop}" width="${iconSize}" height="${iconSize}" rx="${iconRadius}" ry="${iconRadius}" fill="#0D352C" filter="url(#shadow)"/>` +
          `<text x="${Math.round(pxW / 2)}" y="${titleY}" text-anchor="middle" ` +
          `font-family="-apple-system, BlinkMacSystemFont, 'SF Pro Display', 'Segoe UI', sans-serif" ` +
          `font-size="${titleFontSize}" font-weight="700" letter-spacing="${Math.round(titleFontSize * 0.02)}" ` +
          `fill="${theme.titleColor}">Salawat</text>` +
          `</svg>`
      );

      await sharp(bgSvg)
        .composite([{ input: iconBuf, left: iconLeft, top: iconTop }])
        .png({ compressionLevel: 9 })
        .toFile(outPath);

      generated += 1;
    }
  }

  return generated;
}

async function main() {
  console.log(`Source icon: ${SOURCE_ICON}`);
  await generateIcons();
  console.log('Generated app icons in web/public/ and web/public/icons/');
  const splashCount = await generateSplashScreens();
  console.log(`Generated ${splashCount} iOS/iPadOS splash screens in web/public/splash/`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
