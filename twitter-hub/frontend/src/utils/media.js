// 相簿裡的檔案是圖片還是影片：後端存的檔名副檔名就是 mp4 / webm / mov
export function isVideoUrl(url) {
  return /\.(mp4|webm|mov)$/i.test((url || '').split('?')[0])
}
