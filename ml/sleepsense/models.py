"""Model definitions.

``TemporalSleepNet`` is the Phase 5 model: a small convolutional epoch encoder
followed by a bidirectional GRU over 11-21 neighbouring 30-second epochs. The
centre epoch is classified using its neighbours, which lets the network learn
sleep continuity instead of scoring every epoch in isolation.

The legacy ``CNN_LSTM`` is retained only so the shipped
``cnn_lstm_model_weights.pth`` can still be used as a compatibility fallback.
"""

from __future__ import annotations

import torch
import torch.nn as nn

from .config import ModelConfig
from .labels import NUM_CLASSES


class EpochEncoder(nn.Module):
    """Strided 1-D CNN that maps one 30-second epoch to an embedding."""

    def __init__(self, embed_dim: int = 128) -> None:
        super().__init__()
        self.features = nn.Sequential(
            nn.Conv1d(1, 32, kernel_size=15, stride=2, padding=7),
            nn.BatchNorm1d(32),
            nn.GELU(),
            nn.Conv1d(32, 64, kernel_size=7, stride=2, padding=3),
            nn.BatchNorm1d(64),
            nn.GELU(),
            nn.Conv1d(64, 96, kernel_size=5, stride=2, padding=2),
            nn.BatchNorm1d(96),
            nn.GELU(),
            nn.Conv1d(96, embed_dim, kernel_size=3, stride=2, padding=1),
            nn.BatchNorm1d(embed_dim),
            nn.GELU(),
        )
        self.pool = nn.AdaptiveAvgPool1d(1)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        # x: (batch * epochs, 1, samples)
        return self.pool(self.features(x)).squeeze(-1)


class TemporalSleepNet(nn.Module):
    """Context-aware sleep stage classifier."""

    def __init__(self, config: ModelConfig) -> None:
        super().__init__()
        self.context_epochs = config.context_epochs
        self.encoder = EpochEncoder(config.embed_dim)
        self.temporal = nn.GRU(
            input_size=config.embed_dim,
            hidden_size=config.gru_hidden,
            num_layers=1,
            batch_first=True,
            bidirectional=True,
        )
        self.norm = nn.LayerNorm(2 * config.gru_hidden)
        self.dropout = nn.Dropout(config.dropout)
        self.head = nn.Linear(2 * config.gru_hidden, config.num_classes)

    def forward(self, epochs: torch.Tensor) -> torch.Tensor:
        """Classify the centre epoch of each window.

        ``epochs`` is ``(batch, context_epochs, samples)``; the output is
        ``(batch, num_classes)``. Only the centre position is used so training
        and inference share exactly one objective.
        """

        if epochs.ndim != 3:
            raise ValueError(f"expected (batch, epochs, samples), got {tuple(epochs.shape)}")
        batch, steps, samples = epochs.shape
        embeddings = self.encoder(epochs.reshape(batch * steps, 1, samples))
        embeddings = embeddings.reshape(batch, steps, -1)
        sequence, _ = self.temporal(embeddings)
        centre = sequence[:, steps // 2, :]
        return self.head(self.dropout(self.norm(centre)))

    def count_parameters(self) -> int:
        return sum(parameter.numel() for parameter in self.parameters() if parameter.requires_grad)


class CNN_LSTM(nn.Module):
    """Legacy architecture kept for the pre-existing weight file."""

    def __init__(self, input_channels: int = 1, num_classes: int = NUM_CLASSES) -> None:
        super().__init__()
        self.conv1 = nn.Conv1d(input_channels, 64, kernel_size=3, stride=1, padding=1)
        self.pool = nn.MaxPool1d(kernel_size=2, stride=2)
        self.lstm = nn.LSTM(64, 128, batch_first=True)
        self.fc1 = nn.Linear(128, 256)
        self.fc2 = nn.Linear(256, num_classes)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        x = self.pool(self.conv1(x))
        x = x.permute(0, 2, 1)
        x, _ = self.lstm(x)
        x = x[:, -1, :]
        x = self.fc1(x)
        return self.fc2(x)


def build_model(config: ModelConfig) -> TemporalSleepNet:
    return TemporalSleepNet(config)
