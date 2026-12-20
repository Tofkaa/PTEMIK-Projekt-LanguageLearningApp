export const PASSWORD_REQUIREMENTS = 'Legalább 15 karakter, kisbetű, nagybetű, szám és speciális karakter szükséges.';
export function passwordError(value) {
    if (typeof value !== 'string' || [...value].length < 15) return 'A jelszó legalább 15 karakter legyen.';
    if (/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value))
        return 'A jelszó nem tartalmazhat vezérlő vagy láthatatlan formázó karaktert.';
    if (new TextEncoder().encode(value).length > 72)
        return 'A jelszó legfeljebb 72 UTF-8 bájt lehet; az ékezetes karakterek több bájtot foglalhatnak.';
    if (!/\p{Ll}/u.test(value) || !/\p{Lu}/u.test(value) || !/[0-9]/.test(value) || !/[\p{P}\p{S}]/u.test(value))
        return 'A jelszó tartalmazzon kisbetűt, nagybetűt, számot és speciális karaktert is.';
    const simple = value
        .normalize('NFKD')
        .toLowerCase()
        .replace(/\p{M}/gu, '')
        .replace(/[^a-z0-9]/g, '');
    if (/^(?:password|passw0rd|jelszo|qwerty|asdfgh|letmein|welcome|admin|iloveyou|changeme)[0-9]*$/.test(simple))
        return 'Ez túl gyakori jelszó. Válassz hosszabb, egyedi jelszót vagy jelmondatot.';
    return '';
}
