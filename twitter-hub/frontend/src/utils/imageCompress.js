// 圖片壓縮(JPG / PNG)。預設在瀏覽器裡用 Canvas 重新編碼，檔案不會離開你的電腦：
// JPG 依品質重新壓縮；PNG 保持無損或轉成 JPG；可限制最長邊。重新編碼會去掉 EXIF 等中繼資料。
// 兩種「無損轉換」瀏覽器做不到，要交給後端(需要登入)，而且後端轉完會驗證：
// JPG → JXL(JPEG 無損轉碼，可還原成位元組相同的 JPG)、PNG → 無損 WebP(逐像素相同)。
import { convertOnServer } from '../api'

export const SUPPORTED_TYPES = ['image/jpeg', 'image/png']

export function isSupported(file) {
  return SUPPORTED_TYPES.includes(file.type) || /\.(jpe?g|png)$/i.test(file.name)
}

function isPng(file) {
  return file.type === 'image/png' || (!file.type && /\.png$/i.test(file.name))
}

/** 輸出檔名：格式變了就換副檔名(newExt 例如 'jpg'、'jxl'、'webp')，沒變(null)就維持原名。 */
export function outputName(path, newExt) {
  return newExt ? path.replace(/\.[^./\\]+$/, '') + '.' + newExt : path
}

/** 縮小後的尺寸(不放大)；maxEdge 為 0 = 不縮小。 */
export function targetSize(width, height, maxEdge) {
  if (!maxEdge || Math.max(width, height) <= maxEdge) return { width, height }
  const scale = maxEdge / Math.max(width, height)
  return { width: Math.max(1, Math.round(width * scale)), height: Math.max(1, Math.round(height * scale)) }
}

function toBlob(canvas, type, quality) {
  return new Promise((resolve, reject) => {
    canvas.toBlob((b) => (b ? resolve(b) : reject(new Error('瀏覽器無法輸出這個格式'))), type, quality)
  })
}

/** 交給後端做無損轉換；轉完沒有比原檔小就沿用原檔。 */
async function convertViaServer(file, kind, ext) {
  const blob = await convertOnServer(kind, file)
  if (blob.size >= file.size) return { blob: file, ext: null, kept: true }
  return { blob, ext, kept: false }
}

/**
 * @param {File} file
 * @param {{quality: number, maxEdge: number, jpgMode: 'jpeg'|'jxl', pngMode: 'png'|'jpeg'|'webp'}} opts quality 0.1~1
 * @returns {Promise<{blob: Blob, ext: string|null, kept: boolean}>}
 *   ext = 輸出檔的新副檔名(格式變了才有)；kept = 轉完沒有比原檔小，沿用原檔
 */
export async function compressImage(file, opts) {
  const isPngFile = isPng(file)
  if (!isPngFile && opts.jpgMode === 'jxl') return convertViaServer(file, 'jpg-to-jxl', 'jxl')
  if (isPngFile && opts.pngMode === 'webp') return convertViaServer(file, 'png-to-webp', 'webp')
  return compressInBrowser(file, opts)
}

async function compressInBrowser(file, opts) {
  const bitmap = await createImageBitmap(file) // 會套用照片的旋轉資訊
  try {
    const { width, height } = targetSize(bitmap.width, bitmap.height, opts.maxEdge)
    const resized = width !== bitmap.width || height !== bitmap.height
    const png = isPng(file)
    const toJpeg = !png || opts.pngMode === 'jpeg'
    const canvas = document.createElement('canvas')
    canvas.width = width
    canvas.height = height
    const ctx = canvas.getContext('2d')
    if (toJpeg) {
      // JPG 沒有透明：PNG 轉 JPG 時透明的地方填白，不然會變黑
      ctx.fillStyle = '#ffffff'
      ctx.fillRect(0, 0, width, height)
    }
    ctx.drawImage(bitmap, 0, 0, width, height)
    const blob = await toBlob(canvas, toJpeg ? 'image/jpeg' : 'image/png', opts.quality)
    // 沒有縮小，而且結果不比原檔小：沿用原檔(重新編碼反而可能變大，尤其是 PNG；PNG 轉 JPG 也一樣，轉了更大就不轉)
    if (!resized && blob.size >= file.size) {
      return { blob: file, ext: null, kept: true }
    }
    return { blob, ext: png && toJpeg ? 'jpg' : null, kept: false }
  } finally {
    bitmap.close()
  }
}

export function formatBytes(n) {
  if (n < 1024) return n + ' B'
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB'
  if (n < 1024 * 1024 * 1024) return (n / 1024 / 1024).toFixed(2) + ' MB'
  return (n / 1024 / 1024 / 1024).toFixed(2) + ' GB'
}

/** 把拖進來的資料夾展開成檔案清單(含子資料夾)；每個項目帶相對路徑。 */
export async function filesFromDrop(dataTransfer) {
  const out = []
  const walk = async (entry) => {
    if (entry.isFile) {
      const file = await new Promise((res, rej) => entry.file(res, rej))
      out.push({ file, path: entry.fullPath.replace(/^\//, '') })
    } else if (entry.isDirectory) {
      const reader = entry.createReader()
      while (true) {
        const batch = await new Promise((res, rej) => reader.readEntries(res, rej))
        if (!batch.length) break
        for (const child of batch) await walk(child)
      }
    }
  }
  const entries = []
  for (const item of dataTransfer.items || []) {
    const entry = item.webkitGetAsEntry && item.webkitGetAsEntry()
    if (entry) entries.push(entry)
  }
  if (entries.length) {
    for (const e of entries) await walk(e)
  } else {
    for (const f of dataTransfer.files || []) out.push({ file: f, path: f.name })
  }
  return out
}
