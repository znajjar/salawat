import { describe, expect, it } from 'vitest';
import { parseInviteInput } from '../inviteParser';

describe('parseInviteInput (parity with Android InviteLinkParserTest)', () => {
  it('parses custom deep link with encoded server', () => {
    const parsed = parseInviteInput(
      'salawat://join?code=ab12cd34&server=http%3A%2F%2F192.168.1.50%3A8080'
    );
    expect(parsed).toEqual({
      code: 'AB12CD34',
      serverUrl: 'http://192.168.1.50:8080',
    });
  });

  it('parses web join URL', () => {
    const parsed = parseInviteInput('https://salawat.example.com/join/xy99zz11');
    expect(parsed).toEqual({
      code: 'XY99ZZ11',
      serverUrl: 'https://salawat.example.com',
    });
  });

  it('parses raw code with trimming and uppercasing', () => {
    const parsed = parseInviteInput('  k7m9p2q4  ');
    expect(parsed).toEqual({
      code: 'K7M9P2Q4',
      serverUrl: null,
    });
  });

  it('rejects blank or invalid inputs', () => {
    expect(parseInviteInput('   ')).toBeNull();
    expect(parseInviteInput('salawat://join')).toBeNull();
    expect(parseInviteInput('not a valid code!!')).toBeNull();
  });
});
