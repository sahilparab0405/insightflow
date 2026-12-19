# Production image for InsightFlow Python FastAPI Analytics Service (Render Free 512 MB target)
FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    MPLBACKEND=Agg

RUN groupadd --system insightflow && useradd --system --gid insightflow insightflow
WORKDIR /app

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

COPY app app
RUN chown -R insightflow:insightflow /app

USER insightflow
EXPOSE 8001

# Single worker keeps Pandas/NumPy/Matplotlib RSS within 512 MB; binds Render's PORT on 0.0.0.0
CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8001} --workers 1"]
