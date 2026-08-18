class ExtractionError(Exception):
    """Raised when Ollama fails, or its response doesn't match our schema.

    Carries the raw model output (if any) so a caller can log it into
    raw_entries.parse_error for later debugging/retry.
    """

    def __init__(self, message: str, raw_output: str | None = None):
        super().__init__(message)
        self.raw_output = raw_output
