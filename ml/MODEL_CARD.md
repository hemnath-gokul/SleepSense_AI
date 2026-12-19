# SleepSense sleep-staging model card

## Model details

| | |
| --- | --- |
| Name | `TemporalSleepNet` (version `temporal-v1`) |
| Task | 5-class sleep staging: Wake, N1, N2, N3, REM |
| Input | 30 s EEG epochs at 100 Hz (3000 samples), filtered and decimated to 750 samples (see "Time scale") |
| Context | 15 neighbouring epochs (7.5 min) per prediction |
| Architecture | 4 strided Conv1d blocks -> 128-d epoch embedding -> bidirectional GRU (96) -> linear head |
| Parameters | 214,885 (< 5 M budget) |
| Output | Per-epoch logits; softmax probabilities; optional Viterbi path |
| Artifacts | `artifacts/<version>.pt`, `.onnx`, `.json`, `manifest.json` |
| Runtime | ONNX Runtime CPU (default), Torch CPU fallback, legacy `.pth`, spectral heuristic |
| Owner | SleepSense AI (internal) |
| License | Internal project, not for clinical redistribution |

## Time scale

Earlier versions described each 3000-sample epoch as 3 s at 1000 Hz. The
training recordings are actually 30 s at 100 Hz: one of them matches the public
Sleep-EDF recording `SC4001E0` (Fpz-Cz) sample for sample, and sleep spindles in
the others only fall at 12-15 Hz on that scale. The preprocessing still uses the
nominal 1000 Hz, so its "0.5-50 Hz" band-pass is really 0.05-5 Hz. Changing that
requires retraining.

## Intended use

Consumer/research sleep staging from single-channel EEG uploaded to the
SleepSense app. Outputs are estimates that populate a hypnogram, stage
distribution, and a plain-language summary.

**Not** intended for diagnosis, treatment decisions, sleep-disorder screening,
or any use where an error could cause harm. The service labels its output as
an automated estimate in every report.

## Training data

Measured by `ml/tools/baseline_audit.py` (`ml/audit/baseline-report.json`):

| | |
| --- | --- |
| Files scanned | 9 |
| Unique recordings (SHA-256) | 7 |
| Duplicate group | 3 identical files counted once |
| 30 s epochs | 8,163 |
| Total duration | ~68 h |
| Labels | file-wise, 5 stages |
| Subject identifiers | none available |

| Stage | Epochs | Share |
| --- | ---: | ---: |
| Wake | 2,052 | 25.14% |
| N1 | 377 | 4.62% |
| N2 | 3,240 | 39.69% |
| N3 | 992 | 12.15% |
| REM | 1,502 | 18.40% |

Labels are attached to uploaded files as a whole recording. They were not
re-scored for this project, and no inter-rater agreement study exists.

## Training procedure

* Splits: leave-one-recording-out; for each fold a second recording is used
  for early stopping and temperature fitting, so the test night never touches
  model selection.
* Loss: cross-entropy with inverse-frequency class weights and 0.05 label
  smoothing (N1 is 4.6% of epochs).
* Optimiser: AdamW (lr 1e-3, weight decay 0.01), `ReduceLROnPlateau` on
  validation macro-F1, gradient clipping 1.0, early stopping (patience 6).
* Augmentation: random time shift (+-0.25 s), +-10% amplitude scaling,
  Gaussian noise 0.05 on z-scored epochs.
* Determinism: fixed seeds, deterministic Torch algorithms, recordings sorted
  by filename, SHA-256 dedupe.
* Post-processing: temperature scaling fitted on the validation recording,
  then Viterbi decoding with a transition matrix estimated from training
  recordings only.
* CPU training subsamples every 2nd epoch for the LORO study
  (`--train-stride 2`, 24-epoch cap with early stopping); the deployment
  checkpoint uses every epoch (18 epochs, best 12).

## Evaluation

Protocol: leave-one-recording-out over the 7 unique nights. Predictions are
scored per 30 s epoch and after majority-vote grouping into 5-minute
blocks (10 model epochs each). The served default is raw argmax; the
smoothed row is the opt-in Viterbi path. Reporting both shows that smoothing
raises accuracy and kappa but lowers macro F1 on the unseen night, so it is not
presented as a strict improvement. Raw LORO output:
`ml/audit/loro-report.json` and `ml/audit/loro-report.md`.

<!-- LORO_METRICS_START -->

Generated: 2026-12-11T07:38:51+00:00  
Protocol: leave-one-recording-out with an inner validation recording  
Recordings: 7; epochs: 8163

### Per held-out recording (30 s epochs, Viterbi-smoothed)

| Recording | Epochs | Accuracy | Balanced acc. | Macro F1 | Kappa | Raw macro F1 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `1740378992537.pt` | 591 | 0.7496 | 0.6284 | 0.6347 | 0.6631 | 0.6539 |
| `1774598405124.pt` | 687 | 0.7467 | 0.6628 | 0.6223 | 0.6200 | 0.5952 |
| `1774608234169.pt` | 1899 | 0.7072 | 0.5608 | 0.5659 | 0.5950 | 0.6543 |
| `1774608460703.pt` | 519 | 0.5684 | 0.5124 | 0.4465 | 0.4062 | 0.4022 |
| `1796300944803.pt` | 559 | 0.7120 | 0.6606 | 0.6121 | 0.5992 | 0.5637 |
| `1796384832952.pt` | 1966 | 0.7187 | 0.6106 | 0.5978 | 0.5909 | 0.5953 |
| `1796457302246.pt` | 1942 | 0.6339 | 0.4778 | 0.4959 | 0.4752 | 0.5252 |

### Aggregate across all held-out epochs

| Resolution | Epochs | Accuracy | Balanced acc. | Macro F1 | Kappa |
| --- | ---: | ---: | ---: | ---: | ---: |
| 30 s, Viterbi-smoothed | 8163 | 0.6904 | 0.5621 | 0.5704 | 0.5622 |
| 30 s, raw argmax | 8163 | 0.6503 | 0.6077 | 0.5871 | 0.5421 |
| 5 min majority, Viterbi-smoothed | 819 | 0.5958 | 0.2753 | 0.2797 | 0.1458 |

Mean per-recording macro F1: **0.5679** (sd 0.0657).

### Per-class scores (30 s epochs, Viterbi-smoothed, all held-out nights)

| Stage | Support | Precision | Recall | F1 |
| --- | ---: | ---: | ---: | ---: |
| Wake | 2052 | 0.8365 | 0.6754 | 0.7474 |
| N1 | 377 | 0.2152 | 0.0451 | 0.0746 |
| N2 | 3240 | 0.6764 | 0.8272 | 0.7442 |
| N3 | 992 | 0.7548 | 0.6734 | 0.7118 |
| REM | 1502 | 0.5601 | 0.5892 | 0.5743 |

Every test recording was excluded from training, early stopping, and
temperature fitting. Viterbi smoothing uses a transition matrix estimated
from training recordings only; on an unseen night it can lower macro F1
relative to raw argmax, so both rows are reported.
All values above come from `ml/audit/loro-report.json`.

<!-- LORO_METRICS_END -->

## Deployment artifact

`artifacts/manifest.json` points at the active checkpoint (`temporal-v1`):
214,885 parameters, 0.87 MB ONNX graph, temperature 0.9792, Viterbi smoothing
enabled. It is trained on six of the seven nights; the remaining night is used
only for early stopping and temperature fitting (best epoch 12 of 18). The LORO
table above is still the honest estimate for unseen nights, because the
deployment model has seen one more night than any LORO fold; the selection
night's 0.61 raw macro F1 is optimistically biased and is not reported as a
test result. Load it with `ML_INFERENCE_BACKEND=auto`; the service prefers the
exported ONNX graph and falls back to Torch, legacy weights, or the heuristic.

## Calibration and abstention

Temperature scaling minimises validation NLL. Argmax predictions are
temperature-invariant; probabilities and the `confidence` field are the
calibrated outputs. There is no abstention mechanism: every epoch receives a
stage, and low-confidence epochs are only visible through `confidence`.

## Explainability

* `POST /explain` returns occlusion importance over the 15-epoch window
  (which neighbouring epochs changed the centre prediction).
* `sleepsense/explain.py` implements Grad-CAM-style gradient importance for
  the Torch model.
* Both are descriptive aids, not causal evidence.

## Limitations

* **Tiny, file-wise dataset.** 7 recordings / 68 h is far below clinical sleep
  staging datasets; metrics have wide uncertainty.
* **No subject-wise split.** With no subject IDs, the same person may appear
  in more than one file. Reported accuracy can therefore be optimistic
  relative to a new-patient setting.
* **Severe N1 imbalance.** N1 is 4.6% of epochs; per-class N1 scores are
  noisy and should be read with the support column.
* **Labels are single-rater file-level annotations**, not consensus AASM
  scoring.
* **Single channel.** No EOG/EMG means REM and N1 rely on EEG alone.
* **Per-epoch filtering.** Zero-phase filtering inside one epoch creates
  edge transients for very large artifacts; the same preprocessing is applied
  in training and serving, so behaviour is consistent but not artefact-proof.
* **Legacy `.pt` fallback.** Without a trained artifact the service returns
  legacy CNN-LSTM or heuristic predictions; `/health` marks these `degraded`.
* **`.pt` files are pickles.** Loading a `.pt` upload uses `torch.load`, which
  can execute code embedded in the file (the original service did the same).
  Only expose `/predict-upload` to trusted users, and prefer `.npy`/`.edf` or
  ONNX serving for untrusted input.
* **30 s grouping is a majority vote**, not a full AASM rule engine (no
  arousal/epoch-continuity rules).
* **Viterbi smoothing is not always better.** The transition prior is estimated
  from training nights; on some unseen nights it lowers macro F1 relative to
  raw argmax. Both values are reported in the evaluation table.

## Ethical and operational notes

* Outputs must be presented as estimates with the built-in disclaimer.
* Do not use for triage, diagnosis, or insurance decisions.
* Uploaded EEG is personal data; recordings are not committed to the
  repository and model artifacts are gitignored.
* Report the model version (`model_version`) with any result so stale outputs
  can be traced.
* Retraining requires re-running the LORO report; do not copy metrics between
  model versions.
