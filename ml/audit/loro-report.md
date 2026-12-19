# Leave-one-recording-out evaluation

Generated: 2026-12-11T07:38:51+00:00

| Held-out recording | Epochs | Accuracy | Balanced acc. | Macro F1 | Kappa |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1740378992537.pt | 591 | 0.7496 | 0.6284 | 0.6347 | 0.6631 |
| 1774598405124.pt | 687 | 0.7467 | 0.6628 | 0.6223 | 0.6200 |
| 1774608234169.pt | 1899 | 0.7072 | 0.5608 | 0.5659 | 0.5950 |
| 1774608460703.pt | 519 | 0.5684 | 0.5124 | 0.4465 | 0.4062 |
| 1796300944803.pt | 559 | 0.7120 | 0.6606 | 0.6121 | 0.5992 |
| 1796384832952.pt | 1966 | 0.7187 | 0.6106 | 0.5978 | 0.5909 |
| 1796457302246.pt | 1942 | 0.6339 | 0.4778 | 0.4959 | 0.4752 |

| Aggregate (all held-out epochs) | Epochs | Accuracy | Balanced acc. | Macro F1 | Kappa |
| --- | ---: | ---: | ---: | ---: | ---: |
| 3-second epochs | 8163 | 0.6904 | 0.5621 | 0.5704 | 0.5622 |
| 30-second AASM epochs | 819 | 0.5958 | 0.2753 | 0.2797 | 0.1458 |

Mean per-recording macro F1: 0.5679 ± 0.0657.

Every test recording is excluded from both training and early stopping/calibration.
