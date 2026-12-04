// Records the person through their microphone, for a spoken prompt.
// The sound is turned into plain samples here, so the back end needs nothing
// but Whisper: 16 bit, one channel, 16000 a second, lowest byte first.

const SAMPLE_RATE = 16000;

export interface Recording {
  // Stops recording, and gives the samples
  stop(): Promise<ArrayBuffer>;
  // Stops recording, and throws the sound away
  cancel(): void;
}

export function canRecord(): boolean {
  return (
    typeof navigator !== 'undefined' &&
    !!navigator.mediaDevices?.getUserMedia &&
    typeof MediaRecorder !== 'undefined' &&
    typeof OfflineAudioContext !== 'undefined'
  );
}

// Asks for the microphone, then records until stopped
export async function startRecording(): Promise<Recording> {
  const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
  const release = () => stream.getTracks().forEach((track) => track.stop());
  let recorder: MediaRecorder;
  try {
    recorder = new MediaRecorder(stream);
  } catch (problem) {
    release();
    throw problem;
  }
  const parts: Blob[] = [];
  recorder.ondataavailable = (event) => {
    if (event.data.size > 0) {
      parts.push(event.data);
    }
  };
  const stopped = new Promise<void>((resolve) => {
    recorder.onstop = () => resolve();
  });
  recorder.start();

  const finish = async () => {
    if (recorder.state !== 'inactive') {
      recorder.stop();
    }
    await stopped;
    release();
  };

  return {
    stop: async () => {
      await finish();
      return toSamples(new Blob(parts, { type: recorder.mimeType }));
    },
    cancel: () => {
      void finish();
    }
  };
}

// Decodes what the browser recorded, whatever its format, into the samples
async function toSamples(recorded: Blob): Promise<ArrayBuffer> {
  const context = new AudioContext();
  let decoded: AudioBuffer;
  try {
    decoded = await context.decodeAudioData(await recorded.arrayBuffer());
  } finally {
    void context.close();
  }
  const length = Math.max(1, Math.ceil(decoded.duration * SAMPLE_RATE));
  const offline = new OfflineAudioContext(1, length, SAMPLE_RATE);
  const source = offline.createBufferSource();
  source.buffer = decoded;
  source.connect(offline.destination);
  source.start();
  const samples = (await offline.startRendering()).getChannelData(0);
  const buffer = new ArrayBuffer(samples.length * 2);
  const view = new DataView(buffer);
  for (let index = 0; index < samples.length; index++) {
    const sample = Math.max(-1, Math.min(1, samples[index]));
    view.setInt16(index * 2, Math.round(sample * 32767), true);
  }
  return buffer;
}
