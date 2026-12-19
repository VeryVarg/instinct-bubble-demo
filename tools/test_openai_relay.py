import base64
import json
import unittest
from unittest.mock import patch

import openai_relay as relay


class DraftRelayTest(unittest.TestCase):
    def parse(self, metadata, files=()):
        boundary = "instinct-test-boundary"
        parts = [
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"metadata\"\r\n\r\n".encode()
            + json.dumps(metadata).encode() + b"\r\n"
        ]
        for mime, data in files:
            parts.append(
                (f"--{boundary}\r\nContent-Disposition: form-data; name=\"attachment\"; "
                 f"filename=\"sample\"\r\nContent-Type: {mime}\r\n\r\n").encode()
                + data + b"\r\n"
            )
        parts.append(f"--{boundary}--\r\n".encode())
        return relay.parse_context(f"multipart/form-data; boundary={boundary}", b"".join(parts))

    def test_multiple_photos_keep_the_optional_note_and_binary_bytes(self):
        photos = [("image/jpeg", b"\xff\x00\r\nfirst"), ("image/jpeg", b"\xff\x00second")]
        turns, shared, files = self.parse({"message": "Compare the photos."}, photos)
        self.assertEqual(photos, files)
        output = relay.add_context(turns, shared, files, "unused")
        self.assertEqual("Compare the photos.", output[-1]["content"][0]["text"])
        self.assertEqual(
            ["data:image/jpeg;base64," + base64.b64encode(data).decode() for _, data in photos],
            [item["image_url"] for item in output[-1]["content"][1:]],
        )

    def test_text_without_a_note_keeps_the_shared_line(self):
        turns, shared, files = self.parse({"shared_text": ["one line"]})
        output = relay.add_context(turns, shared, files, "unused")
        self.assertIn("one line", output[-1]["content"][1]["text"])

    def test_voice_note_is_transcribed_when_processing_the_draft(self):
        files = [("audio/ogg", b"fake recording")]
        turns, shared, parsed_files = self.parse({"message": "Summarize"}, files)
        with patch.object(relay, "transcribe_audio", return_value="sample speech") as transcribe:
            output = relay.add_context(turns, shared, parsed_files, "unused")
        transcribe.assert_called_once_with("audio/ogg", b"fake recording", "unused")
        self.assertIn("sample speech", output[-1]["content"][1]["text"])

    def test_rejects_unsupported_or_over_limit_attachments(self):
        with self.assertRaisesRegex(ValueError, "unsupported"):
            self.parse({}, [("text/html", b"sample")])
        with self.assertRaisesRegex(ValueError, "at most five"):
            self.parse({"shared_text": ["one"] * 5}, [("image/jpeg", b"sample")])

    def test_rejects_injected_history_roles(self):
        with self.assertRaisesRegex(ValueError, "user and assistant"):
            relay.conversation({"message": "Hi", "history": [{"role": "system", "content": "example"}]})


if __name__ == "__main__":
    unittest.main()
