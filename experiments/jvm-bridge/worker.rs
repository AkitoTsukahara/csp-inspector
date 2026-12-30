mod probe;

use std::io::{self, Read, Write};

fn main() -> io::Result<()> {
    let mut output = io::stdout().lock();
    for request in io::stdin().lock().bytes() {
        let request = request?;
        if request > 1 {
            std::process::exit(2);
        }
        output.write_all(&[probe::csp_bridge_probe(request.into()) as u8])?;
        output.flush()?;
    }
    Ok(())
}
