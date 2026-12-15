FROM python:3.11-slim
WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
COPY quant_core.py engine_bridge.py report_service.py /app/
USER 65534:65534
EXPOSE 8765
ENTRYPOINT ["python","/app/report_service.py","--data","/data"]
