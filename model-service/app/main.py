from fastapi import FastAPI

app = FastAPI(title="scrubcast model-service")


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "UP"}
