interface FailureMessage {
  title: string;
  description: string;
}

/** Explains a failed deletion; `status` is undefined when no answer arrived. */
export const deletionFailure = (status?: number): FailureMessage => {
  if (status === 503) {
    return {
      title: "Deletion not finished",
      description:
        "The recording is hidden, but some of its data is not deleted yet. Retry it under Unfinished deletions.",
    };
  }
  if (status === 409) {
    return {
      title: "Deletion needs a check",
      description:
        "Other data refers to this recording, so it must be checked manually before it can be deleted.",
    };
  }
  if (status === undefined) {
    return {
      title: "No answer from the server",
      description:
        "The deletion may have started. Check your connection, then look at your recordings again.",
    };
  }
  return {
    title: "Delete failed",
    description: "Could not delete the selected recording.",
  };
};
