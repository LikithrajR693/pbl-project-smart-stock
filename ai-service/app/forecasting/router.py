import logging
from datetime import timedelta

import numpy as np
from fastapi import APIRouter, Depends, HTTPException, status

from app.core.security import require_api_key
from app.forecasting.evaluation import VALIDATION_HORIZON, backtest
from app.forecasting.methods import MODELS, ModelError, to_daily_series
from app.schemas.forecasting import (
    DailyForecast,
    ForecastRequest,
    ForecastResponse,
    HorizonForecast,
    ModelEvaluation,
)

logger = logging.getLogger(__name__)

router = APIRouter(
    prefix="/forecasting", tags=["forecasting"], dependencies=[Depends(require_api_key)]
)


@router.post("/predict")
def predict(payload: ForecastRequest) -> ForecastResponse:
    """Compare eligible forecasters with rolling-origin validation, then forecast."""
    start, values, zero_filled_days = to_daily_series(payload.history)
    history_days = len(values)
    last_history_date = start + timedelta(days=history_days - 1)
    evaluations: list[ModelEvaluation] = []
    validated = []

    for spec in MODELS:
        if history_days < spec.min_points:
            evaluations.append(ModelEvaluation(
                model=spec.name,
                label=spec.label,
                status="not_eligible",
                reason=f"Needs at least {spec.min_points} days of history.",
            ))
            continue
        try:
            result = backtest(spec, values, start)
            if result is None:
                evaluations.append(ModelEvaluation(
                    model=spec.name,
                    label=spec.label,
                    status="not_eligible",
                    reason="Not enough history for rolling validation.",
                ))
                continue
            evaluation = ModelEvaluation(
                model=spec.name,
                label=spec.label,
                status="evaluated",
                folds=result.folds,
                mae=round(result.mae, 4),
                rmse=round(result.rmse, 4),
                wape=round(result.wape, 6) if result.wape is not None else None,
            )
            evaluations.append(evaluation)
            validated.append((spec, result, evaluation))
        except Exception as error:
            logger.exception("Forecast model %s failed validation", spec.name)
            evaluations.append(ModelEvaluation(
                model=spec.name,
                label=spec.label,
                status="failed",
                reason=f"Validation failed: {type(error).__name__}.",
            ))

    if not validated:
        status = "insufficient_data" if history_days < min(spec.min_points for spec in MODELS) else "limited"
        return ForecastResponse(
            tenant_id=str(payload.tenant_id),
            product_id=str(payload.product_id),
            status=status,
            confidence="none",
            history_days=history_days,
            zero_filled_days=zero_filled_days,
            last_history_date=last_history_date,
            selected_model=None,
            validation_horizon_days=VALIDATION_HORIZON,
            horizons=[],
            daily=[],
            evaluation=evaluations,
            warnings=["No forecasting method could be validated against this sales history."],
        )

    spec, backtest_result, selected_evaluation = min(
        validated,
        key=lambda item: (item[2].mae if item[2].mae is not None else float("inf"), item[0].name),
    )
    try:
        predictions = np.asarray(spec.fn(values, start, payload.horizon_days), dtype=float)
    except Exception as error:
        logger.exception("Forecast model %s failed to produce a forecast", spec.name)
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=f"Selected forecasting model failed: {type(error).__name__}.",
        ) from error
    if len(predictions) != payload.horizon_days or not np.all(np.isfinite(predictions)):
        raise ModelError("selected model returned an invalid forecast")
    predictions = np.clip(predictions, 0, None)

    error_low, error_high = np.quantile(backtest_result.errors, [0.1, 0.9])
    daily = []
    for offset, expected in enumerate(predictions, start=1):
        scale = np.sqrt(offset)
        daily.append(DailyForecast(
            date=last_history_date + timedelta(days=offset),
            expected=round(float(expected), 3),
            lower_80=round(max(0.0, float(expected + error_low * scale)), 3),
            upper_80=round(max(0.0, float(expected + error_high * scale)), 3),
        ))

    horizon = HorizonForecast(
        horizon_days=payload.horizon_days,
        expected_total=round(sum(point.expected for point in daily), 3),
        lower_80=round(sum(point.lower_80 for point in daily), 3),
        upper_80=round(sum(point.upper_80 for point in daily), 3),
    )
    warnings = []
    if zero_filled_days:
        warnings.append(f"{zero_filled_days} missing calendar days in the sales history were treated as zero sales.")
    if history_days < 90:
        warnings.append("Short sales history: this is a limited estimate, not a reliable long-term forecast.")
    if backtest_result.wape is None:
        warnings.append("Validation windows contained no sales; percentage forecast error could not be calculated.")
    if selected_evaluation.wape is not None and selected_evaluation.wape > 0.5:
        warnings.append("Historical validation error was high; use this forecast with caution.")

    if history_days >= 365 and selected_evaluation.wape is not None and selected_evaluation.wape <= 0.2:
        confidence = "high"
    elif history_days >= 90 and selected_evaluation.wape is not None and selected_evaluation.wape <= 0.4:
        confidence = "medium"
    else:
        confidence = "low"
    forecast_status = "ok" if history_days >= 90 else "limited"

    return ForecastResponse(
        tenant_id=str(payload.tenant_id),
        product_id=str(payload.product_id),
        status=forecast_status,
        confidence=confidence,
        history_days=history_days,
        zero_filled_days=zero_filled_days,
        last_history_date=last_history_date,
        selected_model=spec.name,
        validation_horizon_days=VALIDATION_HORIZON,
        horizons=[horizon],
        daily=daily,
        evaluation=evaluations,
        warnings=warnings,
    )
