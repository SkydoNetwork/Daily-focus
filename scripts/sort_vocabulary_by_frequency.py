from __future__ import annotations

import argparse
from collections import Counter
import os
from pathlib import Path
import tempfile

from wordfreq import zipf_frequency


DEFAULT_INPUT = (
    Path(__file__).resolve().parents[1]
    / "app"
    / "src"
    / "main"
    / "assets"
    / "english_frequency_ranked.txt"
)


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Sort the vocabulary from rarest to most frequent without changing its words."
    )
    parser.add_argument("--input", type=Path, default=DEFAULT_INPUT)
    args = parser.parse_args()
    input_path = args.input.resolve()

    original_text = input_path.read_text(encoding="utf-8")
    lines = original_text.splitlines()
    separators = [index for index, line in enumerate(lines) if not line]
    assert len(separators) <= 1, (
        "Expected at most one blank review-section separator; file was not changed."
    )
    separator = separators[0] if separators else len(lines)
    primary_words = lines[:separator]
    review_words = lines[separator + 1:] if separators else []
    words = primary_words + review_words
    input_count = len(lines)
    assert all(word == word.strip() for word in words), (
        "Expected one trimmed word per non-empty line; file was not changed."
    )

    sorted_primary = [
        word for _, _, word in sorted(
            (
                (-zipf_frequency(word.lower(), "en"), index, word)
                for index, word in enumerate(primary_words)
            ),
            key=lambda item: (item[0], item[1]),
        )
    ]
    sorted_review = [
        word for _, _, word in sorted(
            (
                (zipf_frequency(word.lower(), "en"), index, word)
                for index, word in enumerate(review_words)
            ),
            key=lambda item: (item[0], item[1]),
        )
    ]
    sorted_words = sorted_primary + sorted_review
    assert len(sorted_words) == len(words)
    assert Counter(sorted_words) == Counter(words), (
        "Sorting changed the word multiset; file was not changed."
    )

    output_lines = sorted_primary + ([""] + sorted_review if separators else [])
    output_text = "\n".join(output_lines)
    if original_text.endswith(("\n", "\r")):
        output_text += "\n"

    temporary_path: Path | None = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="w",
            encoding="utf-8",
            newline="",
            dir=input_path.parent,
            delete=False,
        ) as temporary_file:
            temporary_path = Path(temporary_file.name)
            temporary_file.write(output_text)

        staged_lines = temporary_path.read_text(encoding="utf-8").splitlines()
        staged_separator = staged_lines.index("") if "" in staged_lines else len(staged_lines)
        staged_primary = staged_lines[:staged_separator]
        staged_review = staged_lines[staged_separator + 1:] if "" in staged_lines else []
        staged_words = staged_primary + staged_review
        assert len(staged_lines) == input_count
        assert Counter(staged_words) == Counter(words)
        assert ("" in staged_lines) == bool(separators)
        os.replace(temporary_path, input_path)
    finally:
        if temporary_path is not None and temporary_path.exists():
            temporary_path.unlink()

    print(f"Sorted {len(sorted_words)} words in {input_path}")
    print(f"Most frequent examples: {', '.join(sorted_primary[:10])}")
    if sorted_review:
        print(f"Review section begins with: {', '.join(sorted_review[:10])}")


if __name__ == "__main__":
    main()
