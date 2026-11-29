from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from app.schemas.common import ErrorDetail, ErrorResponse


def register_exception_handlers(app: FastAPI) -> None:
    @app.exception_handler(RequestValidationError)
    async def validation_handler(_: Request, exc: RequestValidationError):
        details = [
            ErrorDetail(field=".".join(str(p) for p in e["loc"][1:]) or "body", message=e["msg"])
            for e in exc.errors()
        ]
        body = ErrorResponse(error="validation_error", details=details)
        return JSONResponse(status_code=422, content=body.model_dump())
