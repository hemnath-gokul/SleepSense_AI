/** Saves a blob through a temporary link and always releases its object URL. */
export const saveBlob = (blob: Blob, fileName: string): void => {
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  try {
    link.href = url;
    link.download = fileName;
    document.body.appendChild(link);
    link.click();
  } finally {
    link.remove();
    // Some browsers read the URL just after the click, so it is released later.
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
};

/** The error body of a file request is a blob, so the message comes from the status. */
export const downloadErrorMessage = (status?: number): string => {
  if (status === 401) return "Please sign in again to download this recording.";
  if (status === 404) return "This recording file is no longer available.";
  if (status === undefined) {
    return "Could not reach the server. Check your connection and try again.";
  }
  return "Could not download the recording. Please try again.";
};
