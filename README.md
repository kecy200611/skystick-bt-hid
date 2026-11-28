# SkyStick HID — 手機免驅動藍牙飛行搖桿 (Android APK)

基於 Android 9+ (API 28+) 原生 `BluetoothHidDevice` 打造的**免 Root、電腦免裝任何驅動或 vJoy 外掛**的專業飛行模擬搖桿（HOTAS）應用程式。配對連線後，Windows / Linux / macOS 會直接將手機辨識為標準硬體 **DirectInput 多軸飛行搖桿**。

---

## 核心規格與功能

| 模組 | 實作規格 |
| :--- | :--- |
| **藍牙 HID 描述符** | 標準 USB-IF `Generic Desktop / Joystick (0x04)`，嚴格對齊 11 Bytes (88 bits) 封包 |
| **4 組 16-bit 高精度軸** | **X 軸**：滾轉 (Roll) `-32767 ~ +32767`<br>**Y 軸**：俯仰 (Pitch) `-32767 ~ +32767`<br>**Z 軸**：鎖定式油門 (Throttle) `0% ~ 100%`<br>**Rz 軸**：方向舵偏航 (Rudder，支援觸控自動回中 / 陀螺儀切換) |
| **視角苦力帽 (POV Hat)** | 標準 8 方向數位視角帽 (`N, NE, E, SE, S, SW, W, NW` + 置中 Null State) |
| **戰術按鍵組** | **16 顆獨立多點觸控按鍵 (`B1 ~ B16`)**：機砲扳機、飛彈發射、鎖定、熱誘餌彈、切換武器、雷達、煞車、視角回正、配平 ▲/▼、襟翼 ▲/▼、起落架、減速板、自動駕駛、地圖 |
| **姿態感測與演算法** | 採用 `Sensor.TYPE_GAME_ROTATION_VECTOR`（免受室內磁場干擾），以四元數相對旋轉消弭萬向節死鎖（Gimbal Lock），支援**任意握持角度一鍵置中歸零**、**死區 (Deadzone)** 與 **指數靈敏度曲線 (Expo)** |
| **座艙觸覺回饋** | 油門推桿於 `0% IDLE`、`50% 軍用推力`、`80% 後燃器段位 (AB)`、`100% MAX` 具備震動段落感 |
| **連線穩定機制** | 搭配 Android 14+ 相容之 `connectedDevice` 前景服務與螢幕恆亮，支援 85Hz / 100Hz 高頻回報 |

---

## 手機下載與電腦配對指南

1. 前往本專案的 **GitHub Releases** 頁面，用手機下載並安裝 `SkyStick-HID-latest.apk`。
2. 開啟 App 並授予「鄰近裝置（藍牙連線）」權限。
3. 點擊左上角狀態列 → 點選 **「📡 讓手機藍牙可被搜尋」**，從電腦藍牙設定搜尋並配對手機；配對完成後在手機點選電腦名稱即可顯示 **「🟢 已連線」**。
4. Windows 驗證方式：按 `Win + R` 輸入 `joy.cpl` → 選擇控制器點「內容」，即可測試全部軸向、苦力帽與 16 顆按鈕。
5. 支援遊戲：*Microsoft Flight Simulator (MSFS)*、*DCS World*、*X-Plane*、*War Thunder*、*IL-2 Sturmovik*、*Elite Dangerous*（及透過 Steam Input 轉譯支援 XInput 遊戲）。
