use csp_cli::{scan, Options};
use std::{ffi::OsString, path::Path, process::ExitCode};

const USAGE: &str = "Usage: csp-cli <project-root> <output.sarif> [--scope <project-relative-path>] [--exclude <glob>] [--fail-on-blocked]";

fn main() -> ExitCode {
    let args: Vec<_> = std::env::args_os().skip(1).collect();
    if args.as_slice() == ["--help"] {
        println!("{USAGE}");
        return ExitCode::SUCCESS;
    }
    let Some(options) = parse(&args) else {
        eprintln!("{USAGE}");
        return ExitCode::from(2);
    };
    let fail_on_blocked = options.fail_on_blocked;
    match scan(options) {
        Ok(summary) => {
            println!(
                "CSP Inspector: {} examined, {} blocked, {} unknown, {} excluded, {} failed, {} accepted.",
                summary.examined,
                summary.blocked,
                summary.unknown,
                summary.excluded,
                summary.failed,
                summary.accepted
            );
            ExitCode::from(summary.exit_code(fail_on_blocked))
        }
        Err(error) => {
            eprintln!("{}", error.message());
            ExitCode::from(2)
        }
    }
}

fn parse(args: &[OsString]) -> Option<Options<'_>> {
    let [root, output, rest @ ..] = args else {
        return None;
    };
    let mut scope = None;
    let mut fail_on_blocked = false;
    let mut exclude = Vec::new();
    let mut options = rest.iter();
    while let Some(option) = options.next() {
        match option.to_str()? {
            "--scope" if scope.is_none() => scope = Some(Path::new(options.next()?)),
            "--exclude" => exclude.push(options.next()?.to_str()?),
            "--fail-on-blocked" if !fail_on_blocked => fail_on_blocked = true,
            _ => return None,
        }
    }
    Some(Options {
        root: Path::new(root),
        selection: scope.unwrap_or_else(|| Path::new(".")),
        output: Path::new(output),
        exclude,
        fail_on_blocked,
    })
}
