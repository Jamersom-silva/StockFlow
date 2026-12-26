"""Testa o verificador offline: nenhuma credencial ou Docker necessário."""
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
import maintenance


def archive(path, entries):
    with tarfile.open(path, "w") as out:
        for name, contents, mode in entries:
            item = tarfile.TarInfo(name)
            item.mode = mode
            item.size = len(contents)
            out.addfile(item, io.BytesIO(contents))


class MaintenanceTest(unittest.TestCase):
    def test_valid_and_modified_backup(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "database.dump").write_bytes(b"synthetic dump")
            archive(root / "keys.tar", [("./private.pk8", b"synthetic key", 0o600)])
            archive(root / "images.tar", [])
            manifest = {"format": "stockflow-backup-v1", "schemaVersion": "6",
                        "files": {f: maintenance.digest(root / f) for f in maintenance.FILES}}
            (root / "manifest.json").write_text(json.dumps(manifest))
            self.assertEqual(maintenance.verify(root)["schemaVersion"], "6")
            (root / "database.dump").write_bytes(b"modified")
            with self.assertRaisesRegex(ValueError, "Checksum"):
                maintenance.verify(root)

    def test_unsafe_tar_entries(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "archive.tar"
            for entry in ("../private.pk8", "/private.pk8", "unexpected.pk8"):
                archive(path, [(entry, b"key", 0o600)])
                with self.assertRaises(ValueError):
                    maintenance.validate_tar(path, keys=True)
            archive(path, [("private.pk8", b"key", 0o644)])
            with self.assertRaisesRegex(ValueError, "privada"):
                maintenance.validate_tar(path, keys=True)
            with tarfile.open(path, "w") as out:
                item = tarfile.TarInfo("private.pk8")
                item.type = tarfile.SYMTYPE
                item.linkname = "/etc/passwd"
                item.mode = 0o600
                out.addfile(item)
            with self.assertRaisesRegex(ValueError, "não regular"):
                maintenance.validate_tar(path, keys=True)

    def test_missing_key(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "empty.tar"
            archive(path, [])
            with self.assertRaisesRegex(ValueError, "Chave"):
                maintenance.validate_tar(path, keys=True)


if __name__ == "__main__":
    unittest.main()
