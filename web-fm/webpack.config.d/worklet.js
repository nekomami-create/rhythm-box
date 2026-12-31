// 音声処理係のモジュールでは、いちばん外側の this が undefined になる。
config.output.globalObject = "globalThis";
