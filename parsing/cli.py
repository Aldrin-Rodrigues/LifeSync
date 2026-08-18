"""Manual smoke test: python -m parsing.cli "2 eggs and toast" --type food"""

import argparse

from parsing.errors import ExtractionError
from parsing.extract import extract


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("raw_text")
    parser.add_argument("--type", choices=["food", "workout"], required=True)
    args = parser.parse_args()

    try:
        result = extract(args.raw_text, args.type)
    except ExtractionError as exc:
        print(f"ExtractionError: {exc}")
        if exc.raw_output:
            print(f"raw output: {exc.raw_output}")
        raise SystemExit(1)

    print(result.model_dump_json(indent=2))


if __name__ == "__main__":
    main()
