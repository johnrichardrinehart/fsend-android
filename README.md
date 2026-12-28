# fsend-android

`fsend-android` is an Android client for
[`polius/fsend`](https://github.com/polius/fsend). It sends and receives
end-to-end encrypted files, folders, and text between Android devices and
`fsend` CLI peers.

## Development

Run formatting, static analysis, unit tests, and build checks through the Nix
flake:

```bash
nix fmt "git+file://$HOME/code/dev-worktrees/github.com/johnrichardrinehart/fsend-android/main"
nix flake check --print-build-logs "git+file://$HOME/code/dev-worktrees/github.com/johnrichardrinehart/fsend-android/main"
nix develop "git+file://$HOME/code/dev-worktrees/github.com/johnrichardrinehart/fsend-android/main"
```

## License

This project uses the Zero-Clause BSD license. See [`LICENSE`](LICENSE).
