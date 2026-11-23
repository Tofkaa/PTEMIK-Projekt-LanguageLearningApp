import { describe, expect, it } from 'vitest';
import { passwordError } from './passwordPolicy';
describe('new password policy', () => {
    it.each([
        null,
        '',
        'jelszo',
        'shortAa1!',
        'abcdefghijklmn1!',
        'ABCDEFGHIJKLMN1!',
        'Abcdefghijklmnop!',
        'Abcdefghijklmnop1',
        'Password123456789!',
        'Jelszó1234567890!',
        'Welcome123456789!',
        'Correct-new-2026!\n',
        'Correct-new-2026!\u200B',
    ])('rejects weak or invisible input %j', value => expect(passwordError(value)).not.toBe(''));
    it.each(['Hegyek-Kozott-2026!', 'Árvíztűrő-Jelmondat-7!', 'A long unique phrase 27!', 'Quiet-forest-2026🌳'])(
        'accepts passphrases %s',
        value => expect(passwordError(value)).toBe('')
    );
    it('enforces the actual UTF-8 byte boundary', () => {
        expect(passwordError('Aa1!' + 'x'.repeat(68))).toBe('');
        expect(passwordError('Aa1!' + 'x'.repeat(69))).not.toBe('');
        expect(passwordError('Aa1!' + 'é'.repeat(34))).toBe('');
        expect(passwordError('Aa1!' + 'é'.repeat(35))).not.toBe('');
    });
});
