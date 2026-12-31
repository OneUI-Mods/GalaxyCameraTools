# Galaxy Camera Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Camera Tools 是一款實驗性 Vector 模組，用於擴充三星相機、Samsung Capture、Camera Assistant 與 Expert RAW。每項功能皆可獨立開啟或關閉，專用應用程式與 Camera Assistant 的設定會保持同步。

最新的已簽章正式版 APK 可從 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases) 取得。

## 系統需求

需要 64 位元 ARM（`arm64-v8a`）Galaxy 裝置、Android 15（API 35）以上版本、受支援的 root 環境，以及支援 libxposed API 102 的 Vector。應用程式目標 SDK 為 Android 17（API 37）。

- **Android 15 / One UI 7 與 Android 16 / One UI 8**：在相容的原廠相機版本上支援啟動最佳化與快門聲設定顯示／控制，亦可抑制 Samsung Capture 錄製或擷取相機畫面時的強制音效。
- **Android 17 / One UI 9**：除上述功能外，另支援照片與影片增強、Expert RAW、Camera Assistant、快速面板手電筒及第三方應用程式的 Camera2 附加鏡頭等擴充功能。

## 主要功能

| 功能 | 說明 |
| --- | --- |
| 原廠相機啟動最佳化 | 啟動時略過不必要的廣播接收器註冊 |
| 快門聲控制 | 在原廠相機設定中顯示「快門聲」開關，並在支援版本解除強制播放；於 Android 15–17 亦抑制 Samsung Capture（`com.samsung.android.app.smartcapture`）錄製或截圖相機畫面時的強制音效 |
| 照片預覽 60fps | 在支援的一般照片模式下變焦時維持請求 60fps；輕度溫控通知時保持更新率，高溫時恢復原廠幀率 |
| 輕量化照片預覽 | 降低支援的後置一般照片預覽解析度，同時維持儲存照片的原始解析度 |
| 顯示使用中鏡頭 | 於預覽上方以貼近原廠 UI 的樣式顯示實際使用的實體鏡頭；支援直向與橫向，橫向自動切換為精簡標示 |
| 原廠相機平滑鏡頭切換 | 拍照與錄影時配合螢幕更新率平滑縮放即時預覽，支援超穩定動態攝影與水平鎖定 |
| 永遠不使用 3 倍望遠鏡頭 | 需搭配 KernelSU / APatch / Magisk 專用 HAL 伴侶模組（支援應用程式內安裝與自動更新）。開啟時 3 倍改以廣角裁切，5 倍望遠維持可用；關閉時 HAL 行為 100% 維持原廠 |
| 微距模式 | 於原廠相機模式列表加入「微距」模式（需 HAL 伴侶模組 v0.2.45 以上）。固定使用 0.6x 超廣角鏡頭並維持雷射對焦，最高可縮放至 15x，支援 0.6 / 1 / 2 / 3 / 5 / 10 / 15x 快捷倍率 |
| 一般影片 120fps | 於一般錄影模式新增支援的後置 FHD / UHD 120fps 錄製選項 |
| 超廣角閃光燈／補光燈 | 後置超廣角鏡頭亦可使用原廠閃光燈與錄影補光燈 |
| 閃光期間鎖定對焦 | 保持閃光前的對焦位置，拍攝完成或取消後恢復自動對焦 |
| 快速面板手電筒 | 使用後置相機拍照或一般錄影時亦可控制手電筒 |
| Expert RAW 鏡頭切換 | 縮放視角同時平滑淡入新鏡頭預覽 |
| 第三方應用程式 Camera2 | 於支援的相機應用程式中選擇後置附加鏡頭 |

## 安裝與使用

1. 從 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases) 安裝已簽章的正式版 APK。
2. 在 Vector 中啟用 Galaxy Camera Tools，並依需求勾選下表中的目標應用程式。
3. 安裝或更新 APK 後，強制停止並重新開啟目標應用程式。若勾選 SystemUI，首次啟用或更新後亦需重新載入 SystemUI（可使用 [Galaxy Reload](https://github.com/OneUI-Mods/galaxy-reload)）。
4. 在專用應用程式或 Camera Assistant 中開啟所需功能。首次安裝時，所有相機功能開關皆為關閉。

| 使用功能 | Vector 作用範圍 |
| --- | --- |
| 啟動最佳化、快門聲、照片／影片、使用鏡頭顯示、略過 3 倍望遠、微距模式、超廣角補光燈、對焦鎖定 | 三星相機 |
| 抑制相機畫面錄影與截圖的強制音效 | Samsung Capture（`com.samsung.android.app.smartcapture`） |
| Camera Assistant 附加設定 | Camera Assistant |
| RAW 鏡頭過渡 | Expert RAW |
| 快速面板手電筒 | 三星相機與 SystemUI |
| 第三方應用程式附加鏡頭 | 個別勾選要使用的相機應用程式 |

### 啟用略過 3 倍望遠與微距模式

當 Camera2 在同一後置相機中偵測到廣角及約 3 倍望遠鏡頭時，才會顯示相關設定。微距模式還需要超廣角鏡頭。安裝及啟動時會驗證 CamX 的 SAT 與 MCX 兩個程式庫。目前修補程式適用於雙望遠四鏡頭配置。HAL 不相容時保留原廠行為。

1. 在 Galaxy Camera Tools 的**相機**分頁頂部找到 **HAL 伴侶模組**卡片，點擊安裝（或更新）並授予 root 權限；亦可透過 KernelSU / APatch / Magisk 管理器安裝獨立 ZIP。
2. 首次安裝與每次更新伴侶模組後，請執行**正常重新啟動**。生效後的伴侶模組亦支援軟重啟。
3. 卡片顯示已啟用後，開啟**永遠不使用 3 倍望遠鏡頭**或**微距模式**，並重新開啟三星相機。

開啟 Galaxy Camera Tools 時，若已安裝的伴侶模組舊於內建版本會自動更新。使用微距模式（固定超廣角、15x 變焦、雷射對焦）須更新至 v0.2.45 以上版本的伴侶模組並正常重啟。

### 設定介面與主題

Android 17 提供**相機**、**Expert RAW**、**Camera2**、**狀態與資訊**四個分頁；Android 15 與 16 僅顯示相機與狀態與資訊。

應用程式全面採用 Material 3 淺色／深色主題。於支援裝置上，狀態與資訊中的 **Material You** 預設開啟，會依桌布套用動態配色；關閉或不支援時則使用標準藍色主題。

### 功能設定說明

- **快門聲**：請先於相機分頁開啟解除快門聲地區限制／強制，再到原廠相機設定中切換快門聲。
- **鏡頭切換**：可於相機與 Expert RAW 分頁各自設定平滑切換鏡頭。
- 原廠相機依螢幕更新率以對數曲線連續縮放；切換途中點選其他鏡頭會從目前倍率無縫過渡。
- 即使關閉**照片預覽 60fps**，仍可使用平滑鏡頭切換。
- **Camera2 附加鏡頭**需先授予目標應用程式相機權限並重新開啟；若該應用程式本身不具備鏡頭選擇功能，則無法選取。

### 開機後首次解鎖

需要設定或已儲存分析結果的處理會在開機後首次解鎖時初始化，透過系統事件偵測，不需輪詢或新增常駐服務，後續再次鎖定螢幕也不會重複初始化。

## 支援語言

本應用程式完整支援以下 10 種語言。在 Android 13 以上系統中，亦可透過系統原生的「應用程式語言」設定（設定 → 應用程式 → Galaxy Camera Tools → 語言）單獨指定顯示語言。

- 英文（`en`）
- 日文（`ja`）
- 韓文（`ko`）
- 簡體中文（`zh-CN`）
- 繁體中文（`zh-TW`）
- 俄文（`ru`）
- 葡萄牙文（巴西）（`pt-BR`）
- 印尼文（`id`）
- 土耳其文（`tr`）
- 西班牙文（`es`）

## 更新後相容性檢查

更新目標應用程式後，請先開啟 Galaxy Camera Tools 完成準備，再重新開啟目標應用程式，無需安裝其他 OneUI Mods 應用程式。

模組不依賴固定韌體版本編號清單，而是透過 DexKit 2.3.1 動態比對類別、方法與欄位。若解析失敗或無法唯一識別，將略過對應功能。分析結果依 OS、模組與目標應用程式版本分代快取於內部儲存與記憶體中。

## 限制與使用前確認

- 120fps 僅支援後置 FHD / UHD 的 16:9 規格，不加入 8K、HD、前置或特殊長寬比模式。
- 60fps 照片預覽僅限支援的畫面尺寸，暗處、溫控、前置或鏡頭切換期間仍可能降至 30fps；三星原廠溫控保護維持有效。
- **輕量化照片預覽**僅降低預覽解析度，不改變儲存照片的解析度。
- 閃光鎖定對焦沿用發光前的焦距，主體移動時請重新對焦。
- 快速面板手電筒適用於後置拍照與一般錄影，離開相機時會自動關閉。
- 第三方應用程式附加鏡頭面向標準 Camera2 拍攝路徑，不保證適用所有應用程式、RAW 或特殊工作階段。
- 重要拍攝前建議先進行短片測試，確認影像、音訊及所需功能正常。

## 停用與復原

關閉對應開關並重新開啟目標應用程式即可停用單一功能；若要停用整個模組，請於 Vector 中停用並重新載入目標程序。

崩潰保護（CrashGuard）於模組處理後 2 分鐘內偵測到 3 次確認崩潰時，會自動暫停對該應用程式的修改（正常程序重啟與背景 ANR 不計入）。模組或目標應用程式版本更新時會自動重設，亦可於**狀態與資訊 → 重設崩潰保護**手動重設。

## 開發者資訊與授權

正式版 APK 僅保留 `arm64-v8a` 與上述 10 種語言，透過 R8 縮減程式碼與資源、排除多餘中繼資料並採用 V2/V3 簽章，降低 APK 大小與目標應用程式的 DEX 記憶體用量。模組會立即自作用域外的輔助程序中分離。

建置、設計與驗證方式請參閱[開發者指南](development.md)與[建置環境](build-environment.md)。回報問題時請於 [Issues](https://github.com/OneUI-Mods/GalaxyCameraTools/issues) 附上裝置型號、OS 與目標應用程式版本及重現步驟。

本專案採用 [MIT License](../LICENSE)。於**狀態與資訊 → 開源授權**中可全螢幕檢索並複製應用程式與第三方函式庫授權內文。本專案未包含任何三星應用程式的二進位檔、圖片或程式碼。

[OneUI Mods 應用程式目錄](https://github.com/OneUI-Mods)

## 支持開發

如果這個專案對你有幫助，歡迎透過 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的開發工作。

[![支持開發](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
