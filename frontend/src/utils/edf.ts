/**
 * Reads EDF headers in the browser and can copy one channel into a smaller EDF.
 * Clinical recordings hold many channels but staging uses one, so extracting it
 * turns a file of several hundred megabytes into a few. Files are read in
 * slices, so a large recording never has to fit in memory.
 */

const FIXED_HEADER_BYTES = 256;
const SIGNAL_HEADER_BYTES = 256;
const MAX_SIGNALS = 4096;
const READ_CHUNK_BYTES = 16 * 1024 * 1024;

// Per-signal header fields, in file order.
const FIELD_WIDTHS = [16, 80, 8, 8, 8, 8, 8, 80, 8, 32];
const LABEL_FIELD = 0;
const SAMPLES_FIELD = 8;

export interface EdfInfo {
  signalCount: number;
  channelIndex: number;
  channelLabel: string;
  /** False when no label mentions EEG, so the channel is only a guess. */
  isLabelledEeg: boolean;
  durationSeconds: number;
  /** Size of the file `extractEdfChannel` would produce. */
  extractedBytes: number;
  headerBytes: number;
  recordCount: number;
  recordSeconds: number;
  recordSamples: number;
  channelOffset: number;
  channelSamples: number;
}

const readBytes = async (file: Blob, start: number, end: number) =>
  new Uint8Array(await file.slice(start, end).arrayBuffer());

const text = (bytes: Uint8Array, start: number, width: number) =>
  String.fromCharCode(...bytes.subarray(start, start + width)).trim();

const fieldStart = (field: number, signalCount: number) =>
  FIELD_WIDTHS.slice(0, field).reduce((sum, width) => sum + width, 0) *
  signalCount;

/** Same rule as `_choose_channel` in ml/sleepsense/edf.py. */
const chooseChannel = (labels: string[]): number => {
  const signals = labels
    .map((_, index) => index)
    .filter((index) => !labels[index].toLowerCase().includes("annotation"));
  if (!signals.length) {
    throw new Error(
      "This EDF file contains only annotations (such as a hypnogram), not an EEG signal. Choose the matching PSG recording."
    );
  }
  return (
    signals.find((index) => labels[index].toLowerCase().includes("eeg")) ??
    signals[0]
  );
};

export const readEdfInfo = async (file: Blob): Promise<EdfInfo> => {
  const fixed = await readBytes(file, 0, FIXED_HEADER_BYTES);
  const signalCount = Number(text(fixed, 252, 4));
  const recordSeconds = Number(text(fixed, 244, 8));
  if (
    fixed.length < FIXED_HEADER_BYTES ||
    text(fixed, 0, 8) !== "0" ||
    !Number.isInteger(signalCount) ||
    signalCount < 1 ||
    signalCount > MAX_SIGNALS
  ) {
    throw new Error("This is not a valid EDF file.");
  }

  const headerBytes = FIXED_HEADER_BYTES + signalCount * SIGNAL_HEADER_BYTES;
  const signals = await readBytes(file, FIXED_HEADER_BYTES, headerBytes);
  if (signals.length < signalCount * SIGNAL_HEADER_BYTES) {
    throw new Error("The EDF header is incomplete.");
  }
  const column = (field: number) =>
    Array.from({ length: signalCount }, (_, index) =>
      text(
        signals,
        fieldStart(field, signalCount) + index * FIELD_WIDTHS[field],
        FIELD_WIDTHS[field]
      )
    );

  const labels = column(LABEL_FIELD);
  const samples = column(SAMPLES_FIELD).map(Number);
  const channelIndex = chooseChannel(labels);
  const channelSamples = samples[channelIndex];
  const recordSamples = samples.reduce((sum, count) => sum + count, 0);
  if (
    samples.some((count) => !Number.isInteger(count) || count < 0) ||
    channelSamples < 1 ||
    !(recordSeconds > 0)
  ) {
    throw new Error("The EDF header has an invalid channel layout.");
  }

  // A recorder that stopped early leaves the declared count at -1 or too high.
  const declared = Number(text(fixed, 236, 8));
  const available = Math.floor((file.size - headerBytes) / (recordSamples * 2));
  const recordCount = declared > 0 ? Math.min(declared, available) : available;
  if (recordCount < 1) {
    throw new Error("The EDF file has no data records.");
  }

  return {
    signalCount,
    channelIndex,
    channelLabel: labels[channelIndex] || `Channel ${channelIndex + 1}`,
    isLabelledEeg: labels[channelIndex].toLowerCase().includes("eeg"),
    durationSeconds: recordCount * recordSeconds,
    extractedBytes:
      FIXED_HEADER_BYTES +
      SIGNAL_HEADER_BYTES +
      recordCount * channelSamples * 2,
    headerBytes,
    recordCount,
    recordSeconds,
    recordSamples,
    channelOffset: samples
      .slice(0, channelIndex)
      .reduce((sum, count) => sum + count, 0),
    channelSamples,
  };
};

/** Copies the chosen channel, unmodified, into a single-channel EDF. */
export const extractEdfChannel = async (
  file: File,
  info: EdfInfo
): Promise<File> => {
  const recordBytes = info.recordSamples * 2;
  const channelBytes = info.channelSamples * 2;
  const channelStart = info.channelOffset * 2;
  const data = new Uint8Array(info.recordCount * channelBytes);
  const recordsPerRead = Math.max(1, Math.floor(READ_CHUNK_BYTES / recordBytes));

  for (let first = 0; first < info.recordCount; first += recordsPerRead) {
    const count = Math.min(recordsPerRead, info.recordCount - first);
    const start = info.headerBytes + first * recordBytes;
    const chunk = await readBytes(file, start, start + count * recordBytes);
    for (let record = 0; record < count; record += 1) {
      const from = record * recordBytes + channelStart;
      data.set(
        chunk.subarray(from, from + channelBytes),
        (first + record) * channelBytes
      );
    }
  }

  // Some recorders write many short records; whole seconds keep long
  // recordings under the server's record-count limit.
  const perSecond = 1 / info.recordSeconds;
  const merge = perSecond > 1 && Number.isInteger(perSecond) ? perSecond : 1;
  const recordCount = Math.floor(info.recordCount / merge);
  if (recordCount < 1) {
    throw new Error("The EDF recording is shorter than one second.");
  }

  const source = await readBytes(file, 0, info.headerBytes);
  const header = new Uint8Array(FIXED_HEADER_BYTES + SIGNAL_HEADER_BYTES).fill(32);
  const write = (value: string | number, start: number, width: number) => {
    const padded = String(value).padEnd(width, " ").slice(0, width);
    for (let index = 0; index < width; index += 1) {
      header[start + index] = padded.charCodeAt(index);
    }
  };

  // Version, patient, recording, and start time carry over; the reserved field
  // stays blank because the result is plain EDF without an annotation channel.
  header.set(source.subarray(0, 184));
  write(header.length, 184, 8);
  write(recordCount, 236, 8);
  header.set(source.subarray(244, 252), 244);
  if (merge > 1) write(1, 244, 8);
  write(1, 252, 4);

  let target = FIXED_HEADER_BYTES;
  FIELD_WIDTHS.forEach((width, field) => {
    const from =
      FIXED_HEADER_BYTES +
      fieldStart(field, info.signalCount) +
      info.channelIndex * width;
    header.set(source.subarray(from, from + width), target);
    if (field === SAMPLES_FIELD) {
      write(info.channelSamples * merge, target, width);
    }
    target += width;
  });

  return new File(
    [header, data.subarray(0, recordCount * merge * channelBytes)],
    file.name,
    { type: file.type }
  );
};
