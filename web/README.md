# BreakBox Web（試作）

BreakBox（Android アプリ）の作曲ロジックをブラウザだけで動かす試作版です。
GitHub Pages のような静的ホスティングだけで配信できます（サーバー側の処理は一切ありません）。

## スコープ（意図的に絞ってあります）

フィージビリティ検証の結果、まずは次の構成に絞っています。

- **含む**: 曲構成（オート作曲）／鑑賞モード（終わりなく生成し続けて聴く）／ヘルプ
- **含まない**: パターン・パッド・リード画面での手打ち編集、保存・ライブラリ管理

鑑賞モードは元のアプリと同じく、終わりなく生成し続けて流しっぱなしにします
（[Tone.js](https://tonejs.github.io/) をスケジューラに使ったリアルタイム
再生。詳しくは「仕組み」参照）。曲構成（オート作曲）は長さの決まった曲を
作るので、今まで通り一括でレンダリングして MP3 で書き出せます。

## 仕組み

- `:core` の Kotlin ソースをそのまま `commonMain` に取り込んで使っています
  （`build.gradle.kts` の `kotlin.srcDir("../core/src/main/kotlin")`）。
  `core/build.gradle.kts` 自体は変えていないので、Android アプリ（`:app`）の
  ビルドには影響しません。
- 単一ターゲットの `kotlin("js")` ではなく `kotlin("multiplatform")` + `js()` に
  してあります。core 側で使っている `kotlin.concurrent.Volatile`
  （`@OptionalExpectation`）が、真の共通ソースセット経由でないと解決できない
  ためです。
- 音声合成（ドラム・コード・リード・ベース）はすべて `:core` の procedural
  synthesis（`DrumSynth`/`ToneSynth`）をそのまま使っています。録音したサンプル
  ファイルは一切使っていません（Android アプリ側も同じ作りです）。
- MP3 書き出しは [lamejs](https://github.com/zhuker/lamejs) を使っています。
  ただし npm パッケージの `package.json` の `"main"` は未バンドルのソース
  （`src/js/index.js`）を指しており、`require`/webpack 経由で読み込むと
  未定義のグローバル参照で壊れます。配布物に同梱されている正式なバンドル
  （`lame.min.js`）だけが単体で動く作りなので、`src/main/resources/lame.min.js`
  に静的ファイルとして同梱し、`index.html` で `<script>` タグ読み込みして
  グローバルの `lamejs` を使っています（npm 依存にはしていません）。
- 鑑賞モードのリアルタイム再生は `RealtimeEngine.kt`（web 側）が担っている。
  仕組みは「音の計算は core（Kotlin）がそのままやり、Tone.js には正確な
  タイミングで鳴らす役目だけを任せる」というもの:
  1. `Appreciation.Stream` を 1 ブロック（4 小節）ぶん伸ばすたびに、その
     ブロックの打ち込み（[PlaybackPlan]）を歩いて「どのステップで・どの音を・
     どれだけ鍵を押しているか」を全部洗い出す（`RealtimeNotes.extractBlock`）。
     長さの決め方は `PlaybackEngine.fireStep`（本体の一括ミックス）の
     「次の打点までのステップ数で鍵の長さを決める」のと同じ考え方を、
     鑑賞モード限定（`ChordStyle.BLOCK` 固定）の分だけ写してある。
  2. 洗い出した音符ひとつひとつを `PlaybackEngine.renderSingleTone`
     （ドラムは `DrumSynth.render`）で個別の短い PCM バッファにし、
     ネイティブの `AudioBuffer` に変換して先に用意しておく。
  3. `Tone.getTransport().scheduleRepeat(cb, "16n")` で 16 分音符ごとに
     コールバックを受け、そのステップで鳴る音を `AudioBufferSourceNode` で
     再生する。コールバックが渡してくる `time`（音声クロック基準の正確な
     時刻）で `start()` するので、JS 側の処理にかかった実時間に関係なく
     タイミングがずれない（手元の検証では 32 ステップ通して 1 度もずれなかった）。
  4. 再生中のブロックの 1 つ先までは常にブロックを伸ばして用意しておく
     （先読み）。鳴らし終えたステップのバッファはその場で捨てるので、
     終わりなく聴き続けてもネイティブ AudioBuffer が際限なく貯まることはない。
  5. `dynamic` で受けている Tone.js のオブジェクト（`Transport` など）には
     Kotlin の `let`/`also` 等の拡張関数は使えない（`.let` と書くとそのまま
     プロパティ名として JS 側に渡り、無ければ実行時に落ちる）。素の
     null チェックで書く必要がある（実際にこれで一度はまった）。

## ローカルで動かす

Android ビルド環境（Android SDK）が無い環境でも、`:web` 単体の動作確認は
別の Gradle プロジェクトを用意してソースディレクトリだけ指す、という形で
確認できます（このリポジトリの `build.gradle.kts` はルートで Android Gradle
Plugin を読み込むため、SDK が無い環境では `:web` だけを指定しても
ルートの評価で失敗します）。Android SDK ごと揃った環境（CI など）では
ふつうに

```bash
./gradlew :web:jsBrowserDevelopmentRun   # 開発サーバーで確認
./gradlew :web:jsBrowserDistribution     # 配布用の静的ファイル一式を build/dist/js/productionExecutable に生成
```

で動きます。

## 既知の制限

- 鑑賞モードのリアルタイム再生は、スイング・残響・弾き方（アルペジオ等）・
  メトロノームなど、`PlaybackEngine` 本体が持っている機能の一部を写していない
  （鑑賞モードは元々これらを使わない設定なので実害は無いが、他の用途に
  流用するときは要確認）。
- 鑑賞モードは曲という単位が無いので MP3 書き出しは無い（曲構成にはある）。
- 曲構成（オート作曲）の MP3 エンコードはブラウザの中で行うため、長い曲
  （10 分など）では数秒〜十数秒かかることがある。
- ビジュアライザは元の `LeadTrailVisualizer`（Android 版）の簡易版（グローの
  演出や太鼓の脈動などは省いてある）。
