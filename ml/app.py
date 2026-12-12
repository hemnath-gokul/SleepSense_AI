import os

import gradio as gr  # pyright: ignore[reportMissingImports]
import uvicorn

from api import app  # pyright: ignore[reportMissingImports]

with gr.Blocks(title="SleepSense AI ML API") as demo:
    gr.Markdown(
        "# SleepSense AI — ML Inference Service\n"
        "FastAPI endpoints are active at `/health`, `/predict-upload`, and `/generate_sleep_report`."
    )

# Mount Gradio UI at "/" while preserving FastAPI routes (/health, /predict-upload, /generate_sleep_report)
app = gr.mount_gradio_app(app, demo, path="/")

if __name__ == "__main__":
    host = os.getenv("GRADIO_SERVER_NAME", "0.0.0.0")
    port = int(os.getenv("GRADIO_SERVER_PORT") or os.getenv("PORT") or "7860")
    print(
        f"Starting SleepSense ML server on {host}:{port} "
        f"(GRADIO_SERVER_PORT={os.getenv('GRADIO_SERVER_PORT')}, PORT={os.getenv('PORT')})",
        flush=True,
    )
    uvicorn.run(app, host=host, port=port)
