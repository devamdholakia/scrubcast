FROM python:3.12-slim
RUN useradd --system scrubcast
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
# Only the API and the trained model, training needs the dev requirements and the dataset
COPY app app
USER scrubcast
EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
