# Android 17 / BZI9プロファイル

この記録の検証環境は SM-S948Q、CP2A.260605.016.S948QOPU1BZI9。現行のフックは SDK とホストアプリの契約を確認する。3倍望遠スキップとマクロは別途 [Camera2 と HAL の互換性](camera-hal.md) を確認する。

## 写真

MakerBase.setPublicSetting / setSessionKeysの完了後、PhotoMakerBase.createBuilderConfig / startPreviewRepeating / MakerBase.applySettingsの開始前に実際のmPreviewRequestBuilderMapを検査する。vendor helperへの呼び出しがinliningされた場合にも、preview builderの最終値を整える。still/record mapは変更しない。通常写真MODE_CUSTOM_SETTING=0、Maker type=1、shooting mode=1/2、固定60fps、実際のpreview sizeのSurfaceTexture最小フレーム時間を照合する。capabilityはcacheし、Androidの熱状態はイベントで更新する。Samsung overHeatHintが正の場合にも退避したglobal/physical fpsを復元し、native制限へ戻す。

## 動画

nativeのl9.a2解像度enum、e5 feature map、te.c0通常動画候補、d8.rのcommandと設定対応、g9.qの選択表示をつなぐ。value=trueでpro_videoまたはvideo対応の120fps経路のみを対象にする。背面UHD120には既存のPro側commandを表示に使い、MODE_CUSTOM_SETTING=1の間だけ通常動画の設定キーへ渡す。encoder・sensor mode・bitrateの表は純正を使う。未報告の解像度enumを生成しない。

## Expert RAW

6.0.02.8のCommonEngine.switchCameraを、既存PREVIEW_CHANGE snapshot callbackの後へ受け渡す。前後・比率などの純正アニメーションが既にある場合は二重に要求しない。最大600msのsnapshot待ちと例外時のfallbackを設け、撮影中・背景化・破棄は待ちを取り消す。連続選択は最後のレンズへまとめる。UIの独自コピーや追加Surfaceを作らない。物理カメラを開き直すため、既存のスナップショットをレンズの画角比に合わせて対数補間で拡大・縮小する。新しいプレビューの準備ができ、移動時間の45%（縮小）または52%（拡大）を過ぎると、残りの動きに重ねて95msでフェードする。終了・中止時には表示をリセットする。

## Camera Assistant

5.0.00.7のa1 SettingsFragmentへnative CameraSwitchPreferenceを挿入する。SamsungのテーマとPreferenceScreenを使用し、純正の設定値には保存しない。module providerはホストのcaller packageとUIDを照合し、変更を許可するのはmodule UIとAssistantだけ。

## 写真・動画のライブズーム

写真と動画の `ZoomView.H2` では、純正の倍率テーブルから開始倍率と目標倍率を取得し、`v9.m` の予約を取り消す。`Choreographer` の表示時刻から進捗を求め、対数空間で補間した倍率でレンズボタンと倍率表示を更新する。同じ画面・モードで連続タップした場合は、直前の丸め前の倍率を次の開始倍率に使う。録画の開始前後や写真プレビューの60fps設定によらず、プレビューに静止画を重ねない。

移動時間は倍率比の自然対数の絶対値に応じて260〜430msとする。3次ベジェ曲線の制御点は (1/3, 0.75) と (2/3, 0.999) で、経過時間の10%、25%、50%、75%でそれぞれ約21%、47%、78%、95%進む。Expert RAWも移動時間と補間式を共有する。

カメラへの書き込みは最短14ms間隔で、純正のズーム用ハンドラーに未処理の最新値だけを残す。写真の温度制限中は `PhotoMakerBase` から取得したフレーム番号に合わせ、結果が途切れた場合は96msで送信を再開する。最終倍率は間隔や重複にかかわらず送信し、書き込み後に世代が一致している場合だけ純正の完了処理を呼ぶ。設定をオフにした場合は経過率に対応する純正テーブルの位置から再開する。

スーパー手ブレ補正と水平ロックでは、`H2` の実行中だけアニメーションを省略する分岐を解除する。純正のタッチ判定、対応解像度、fps、録画状態の判定は維持する。倍率テーブルを使わない純正の `ValueAnimator` には同じ曲線と純正の65%の時間（240〜420ms）を適用し、純正の終了処理を維持する。

## 常時処理の軽量化

プレビュー結果の追加hookは1つにまとめ、診断値とピント用sampleへ配る。通常のfps統計は200msごとのmetadata取得と5秒ごとの通知、flash用のmetadataは100msごとにし、保持に入った後のリクエスト制御は従来どおり行う。ズーム診断は1.5秒の窓だけを集計する。フィールド・メソッドの探索はClassValueでcacheし、Motionが繰り返し使うhandleは開始時に確保する。未使用のhook extra mapを遅延生成し、同じstatusのworker taskを重ねて送らない。CPU削減率はこれらの件数だけから推定しない。

## 低負荷プレビュー

vb.g.aでproducer bufferを選び、gd.i.pのPhoto deferred profileも同じ既存a2 enumへ合わせる。vb.g.aとvb.c.kのsetupのみをdeoptimizeする。logical 20のSurfaceTexture出力に存在し、同じ比率・短いframe durationを持つ最大1440px辺の候補を選ぶ。非対応時・前面・他モードではnativeのままにする。OFFは次回のカメラ初期化でnative profileへ戻る。

## 旧方式の検証記録

0.1.3で導入した静止画によるプレビューの切り替えは、現在のSamsung Cameraのズーム処理では使用しない。当時の測定条件と結果は[0.1.3の検証](../device-validation-0.1.3.md)を参照。
