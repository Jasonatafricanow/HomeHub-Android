ARG BASE_IMAGE=python:3.12-slim
FROM ${BASE_IMAGE}
RUN useradd --system --no-create-home --uid 10001 appuser
WORKDIR /app
COPY --chown=appuser:appuser gateway.py /app/gateway.py
COPY --chown=appuser:appuser portal /app/portal
USER appuser
EXPOSE 8780
CMD ["python", "/app/gateway.py"]
