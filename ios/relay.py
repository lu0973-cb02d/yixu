"""relay.py <port> <port of the server> <file>: passes connections on; while the file is there every one of them is cut."""
import asyncio, os, sys
HERE, THERE, CUT = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
live = set()

async def pump(reader, writer):
    try:
        while data := await reader.read(65536):
            writer.write(data)
            await writer.drain()
    except OSError:
        pass
    finally:
        writer.close()

async def serve(reader, writer):
    if os.path.exists(CUT):
        return writer.transport.abort()
    try:
        there = await asyncio.open_connection('localhost', THERE)
    except OSError:
        return writer.close()
    live.update((writer, there[1]))
    await asyncio.gather(pump(reader, there[1]), pump(there[0], writer))
    live.difference_update((writer, there[1]))

async def watch():
    while True:
        if os.path.exists(CUT):
            for writer in list(live):
                writer.transport.abort()
        await asyncio.sleep(.2)

async def main():
    servers = [await asyncio.start_server(serve, host, HERE) for host in ('127.0.0.1', '::1')]
    print('ready', flush=True)
    await asyncio.gather(watch(), *(s.serve_forever() for s in servers))

asyncio.run(main())
