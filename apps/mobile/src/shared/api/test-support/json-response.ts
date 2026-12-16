/** Synthetic HTTP responses still pass through the generated client and shared problem decoder. */
export function json(value: unknown, status = 200) {
  return Response.json(value, {
    status,
    headers: {
      "Content-Type":
        status >= 400 ? "application/problem+json" : "application/json",
    },
  });
}
