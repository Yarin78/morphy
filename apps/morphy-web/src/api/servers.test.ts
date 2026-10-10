import { describe, expect, it } from 'vitest';
import { getOriginServer, legacyRef, normalizeServerUrl, qualify, splitRef } from './servers';

describe('refs', () => {
  it('qualify a server id and an id, and split them again', () => {
    const ref = qualify('local', 'my-games');
    expect(ref).toBe('local/my-games');
    expect(splitRef(ref)).toEqual({ serverId: 'local', id: 'my-games' });
  });

  it('split at the first slash only', () => {
    expect(splitRef('morphy/a/b')).toEqual({ serverId: 'morphy', id: 'a/b' });
  });

  it("take a plain id as the origin's", () => {
    const origin = getOriginServer().id;
    expect(splitRef('world-ch')).toEqual({ serverId: origin, id: 'world-ch' });
    expect(legacyRef('world-ch')).toBe(`${origin}/world-ch`);
    expect(legacyRef('local/my-games')).toBe('local/my-games');
  });
});

describe('normalizeServerUrl', () => {
  it('drops trailing slashes and /api', () => {
    expect(normalizeServerUrl('https://morphy.example.com/')).toBe('https://morphy.example.com');
    expect(normalizeServerUrl('https://morphy.example.com/api/')).toBe('https://morphy.example.com');
    expect(normalizeServerUrl('  http://127.0.0.1:47470 ')).toBe('http://127.0.0.1:47470');
  });

  it('takes https when no scheme is given', () => {
    expect(normalizeServerUrl('morphy.example.com')).toBe('https://morphy.example.com');
  });

  it('takes http for a server on this machine when no scheme is given', () => {
    expect(normalizeServerUrl('127.0.0.1:47471')).toBe('http://127.0.0.1:47471');
    expect(normalizeServerUrl('localhost:47470/')).toBe('http://localhost:47470');
    expect(normalizeServerUrl('[::1]:47470')).toBe('http://[::1]:47470');
    expect(normalizeServerUrl('localhost.example.com')).toBe('https://localhost.example.com');
  });
});
