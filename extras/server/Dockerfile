FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1

WORKDIR /opt/carcloud

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

COPY upstream.py service_health.py relay.py tts_providers.py token_store.py token_admin.py geo.py qr_login.py ./

EXPOSE 8896 8898
CMD ["python", "relay.py"]