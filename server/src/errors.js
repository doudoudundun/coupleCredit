class ApiError extends Error {
  constructor(status, code, message, details) {
    super(message);
    this.status = status;
    this.code = code;
    // 可选结构化上下文（fieldErrors / currentVersion / entityType / entityId 等），
    // 由 sendError 合并进错误 envelope；旧的三参调用不受影响。
    if (details && typeof details === "object") {
      this.details = details;
    }
  }
}

function sendError(res, error, requestId) {
  const isApiError = error instanceof ApiError;
  const rawStatus = error && Number.isInteger(error.status) ? error.status : 500;
  const status = rawStatus >= 400 && rawStatus <= 599 ? rawStatus : 500;
  const isClientError = status >= 400 && status < 500;
  // 非 ApiError 的 5xx（例如 mysql2 抛出的 ER_* 错误码）一律屏蔽内部实现细节
  const exposeError = isApiError || isClientError;
  const code = exposeError && error.code ? error.code : "INTERNAL_ERROR";
  const message = exposeError && error.message ? error.message : "服务器内部错误";
  const payload = {
    code,
    message
  };
  if (isApiError && error.details && typeof error.details === "object") {
    Object.assign(payload, error.details);
  }
  if (requestId) {
    payload.requestId = requestId;
  }
  res.status(status).json({
    ok: false,
    error: payload
  });
}

module.exports = { ApiError, sendError };
