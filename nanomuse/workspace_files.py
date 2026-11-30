"""The files the runtime can expose through its Library, attachments and artifact cards.

This is a pathname policy for the app, not a sandbox for the agent's local tools.
"""

from __future__ import annotations

import os
import stat
from collections.abc import Iterator
from contextlib import suppress
from pathlib import Path

_RESERVED = {"browser-profile", "node_modules", "__pycache__", "venv"}
_DENIED = "Access to this workspace path is not allowed."


def _visible_name(name: str) -> bool:
    if name.startswith(".") or name.casefold() in _RESERVED or "\0" in name:
        return False
    if os.name == "nt":
        # Import lazily: browser tools also depend on this policy.
        from nanomuse.tools.files import windows_rejects

        if ":" in name or windows_rejects(name):
            return False
    try:
        name.encode("utf-8")
    except UnicodeEncodeError:
        return False
    return True


def _is_link(info: os.stat_result) -> bool:
    return stat.S_ISLNK(info.st_mode) or bool(
        getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
    )


class WorkspaceFiles:
    def __init__(self, root: Path, exclude: tuple[Path, ...] = ()):
        self.root = root.resolve()
        excluded = tuple(folder.resolve() for folder in exclude)
        # <data_dir>/workspace is fine; the data dir itself and its contents are not.
        self._excluded = tuple(folder for folder in excluded if folder.is_relative_to(self.root))
        self._excluded_ids: set[tuple[int, int]] = set()
        for folder in excluded:
            with suppress(OSError):
                info = folder.stat()
                if info.st_ino:
                    # Also recognize the directory by identity on case-insensitive filesystems.
                    self._excluded_ids.add((info.st_dev, info.st_ino))

    def _is_excluded(self, path: Path) -> bool:
        return any(path.is_relative_to(folder) for folder in self._excluded)

    def _allowed_entry(self, info: os.stat_result) -> bool:
        return not _is_link(info) and (info.st_dev, info.st_ino) not in self._excluded_ids

    def _path(self, relative: str) -> Path:
        rel = Path(relative)
        target = self.root / rel
        if (
            rel.anchor
            or not rel.parts
            or not all(_visible_name(part) for part in rel.parts)
            or self._is_excluded(target)
        ):
            raise PermissionError(_DENIED)
        return target

    @staticmethod
    def _check_spelling(path: Path) -> None:
        # A Win32 short name need not have the same components as its on-disk name.
        if os.name == "nt" and path.resolve(strict=True) != path:
            raise PermissionError(_DENIED)

    def _check_directory(self, path: Path) -> None:
        info = path.lstat()
        if not self._allowed_entry(info):
            raise PermissionError(_DENIED)
        if not stat.S_ISDIR(info.st_mode):
            raise NotADirectoryError("Not a workspace directory.")
        self._check_spelling(path)

    def _check_parents(self, target: Path, *, create: bool = False) -> None:
        current = self.root
        self._check_directory(current)
        for part in target.parent.relative_to(self.root).parts:
            current /= part
            if create:
                with suppress(FileExistsError):
                    current.mkdir()
            self._check_directory(current)

    def file(self, relative: str) -> tuple[Path, os.stat_result]:
        target = self._path(relative)
        self._check_parents(target)
        info = target.lstat()
        if not self._allowed_entry(info):
            raise PermissionError(_DENIED)
        if not stat.S_ISREG(info.st_mode):
            raise FileNotFoundError("No such file.")
        if info.st_nlink != 1:
            raise PermissionError(_DENIED)
        self._check_spelling(target)
        return target, info

    def upload_path(self, relative: str) -> Path:
        """A destination for exclusive creation; never traverse a linked upload folder."""
        target = self._path(relative)
        self._check_parents(target, create=True)
        return target

    def iter_files(self) -> Iterator[tuple[Path, os.stat_result]]:
        if self._is_excluded(self.root):
            return
        pending = [self.root]
        while pending:
            folder = pending.pop()
            try:
                self._check_directory(folder)
                with os.scandir(folder) as children:
                    for child in children:
                        if not _visible_name(child.name):
                            continue
                        path = Path(child.path)
                        if self._is_excluded(path):
                            continue
                        try:
                            # Windows DirEntry.stat does not fill in st_ino or st_nlink.
                            info = (
                                path.lstat()
                                if os.name == "nt"
                                else child.stat(follow_symlinks=False)
                            )
                        except OSError:
                            continue
                        if not self._allowed_entry(info):
                            continue
                        if stat.S_ISDIR(info.st_mode):
                            pending.append(path)
                        elif stat.S_ISREG(info.st_mode) and info.st_nlink == 1:
                            yield path, info
            except OSError:
                # An unreadable or removed directory does not hide its siblings.
                continue
