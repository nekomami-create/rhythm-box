// 音声処理係の入り口。音は fm-voices.js（web-fm の Kotlin）が作る。
class FmProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.rack = globalThis.createFmRack(sampleRate);
    this.port.onmessage = (event) => this.rack.receive(event.data);
  }

  process(_, outputs) {
    this.rack.render(outputs, currentFrame);
    return true;
  }
}
registerProcessor("fm", FmProcessor);
