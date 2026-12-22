/**
 * Residential areas of Kuwait by governorate, with English and Arabic names, for the checkout address.
 * Customers can still type an area that is not listed. Review with the client before launch.
 */
export interface KuwaitArea { en: string; ar: string; governorate: string }

const GROUPS: Record<string, [string, string][]> = {
  Capital: [
    ['Kuwait City', 'مدينة الكويت'], ['Sharq', 'شرق'], ['Mirqab', 'المرقاب'], ['Qibla', 'القبلة'], ['Dasman', 'دسمان'],
    ['Bneid Al-Qar', 'بنيد القار'], ['Dasma', 'الدسمة'], ['Daiya', 'الدعية'], ['Shamiya', 'الشامية'], ['Shuwaikh', 'الشويخ'],
    ['Shuwaikh Industrial', 'الشويخ الصناعية'], ['Kaifan', 'كيفان'], ['Faiha', 'الفيحاء'], ['Nuzha', 'النزهة'],
    ['Mansouriya', 'المنصورية'], ['Abdullah Al-Salem', 'ضاحية عبدالله السالم'], ['Qadsiya', 'القادسية'], ['Rawda', 'الروضة'],
    ['Adailiya', 'العديلية'], ['Khaldiya', 'الخالدية'], ['Yarmouk', 'اليرموك'], ['Qurtuba', 'قرطبة'], ['Surra', 'السرة'],
    ['Granada', 'غرناطة'], ['Sulaibikhat', 'الصليبيخات'], ['Doha', 'الدوحة'], ['Nahdha', 'النهضة'],
    ['Jaber Al-Ahmad', 'مدينة جابر الأحمد'],
  ],
  Hawalli: [
    ['Hawalli', 'حولي'], ['Salmiya', 'السالمية'], ['Rumaithiya', 'الرميثية'], ['Jabriya', 'الجابرية'], ['Bayan', 'بيان'],
    ['Mishref', 'مشرف'], ['Salwa', 'سلوى'], ['Shaab', 'الشعب'], ['Shuhada', 'الشهداء'], ['Hitteen', 'حطين'],
    ['Siddiq', 'الصديق'], ['Salam', 'السلام'], ['Zahra', 'الزهراء'], ['Mubarak Al-Abdullah', 'مبارك العبدالله'],
    ['Maidan Hawalli', 'ميدان حولي'], ['Bidaa', 'البدع'],
  ],
  Farwaniya: [
    ['Farwaniya', 'الفروانية'], ['Khaitan', 'خيطان'], ['Jleeb Al-Shuyoukh', 'جليب الشيوخ'], ['Abbasiya', 'العباسية'],
    ['Andalus', 'الأندلس'], ['Ardiya', 'العارضية'], ['Ishbiliya', 'إشبيلية'], ['Rabiya', 'الرابية'], ['Rehab', 'الرحاب'],
    ['Rai', 'الري'], ['Omariya', 'العمرية'], ['Firdous', 'الفردوس'], ['Sabah Al-Nasser', 'صباح الناصر'],
    ['Abdullah Al-Mubarak', 'عبدالله المبارك'], ['Dhajeej', 'الضجيج'], ['Riggae', 'الرقعي'], ['Shadadiya', 'الشدادية'],
  ],
  'Mubarak Al-Kabeer': [
    ['Mubarak Al-Kabeer', 'مبارك الكبير'], ['Qurain', 'القرين'], ['Qusour', 'القصور'], ['Adan', 'العدان'],
    ['Sabah Al-Salem', 'صباح السالم'], ['Messila', 'المسيلة'], ['Abu Fatira', 'أبو فطيرة'], ['Fnaitees', 'الفنيطيس'],
    ['Abu Al-Hasaniya', 'أبو الحصانية'], ['Mesayel', 'المسايل'], ['Sabhan', 'صبحان'],
  ],
  Ahmadi: [
    ['Ahmadi', 'الأحمدي'], ['Fahaheel', 'الفحيحيل'], ['Mangaf', 'المنقف'], ['Abu Halifa', 'أبو حليفة'], ['Fintas', 'الفنطاس'],
    ['Mahboula', 'المهبولة'], ['Egaila', 'العقيلة'], ['Riqqa', 'الرقة'], ['Hadiya', 'هدية'], ['Sabahiya', 'الصباحية'],
    ['Dhaher', 'الظهر'], ['Jaber Al-Ali', 'جابر العلي'], ['Fahad Al-Ahmad', 'فهد الأحمد'],
    ['Sabah Al-Ahmad City', 'مدينة صباح الأحمد'], ['Ali Sabah Al-Salem', 'علي صباح السالم'], ['Khairan', 'الخيران'],
    ['Wafra', 'الوفرة'], ['Zour', 'الزور'], ['Mina Abdullah', 'ميناء عبدالله'], ['Shuaiba', 'الشعيبة'],
  ],
  Jahra: [
    ['Jahra', 'الجهراء'], ['Saad Al-Abdullah', 'سعد العبدالله'], ['Oyoun', 'العيون'], ['Naeem', 'النعيم'], ['Qasr', 'القصر'],
    ['Waha', 'الواحة'], ['Taima', 'تيماء'], ['Sulaibiya', 'الصليبية'], ['Nasseem', 'النسيم'], ['Amghara', 'أمغرة'],
    ['Kabd', 'كبد'], ['Abdali', 'العبدلي'], ['Subiya', 'الصبية'],
  ],
};

export const KUWAIT_AREAS: KuwaitArea[] = Object.entries(GROUPS)
  .flatMap(([governorate, areas]) => areas.map(([en, ar]) => ({ en, ar, governorate })));

/** Lower-case Latin, Arabic letter variants unified and diacritics removed, for forgiving matching. */
export function searchKey(value: string): string {
  return value.normalize('NFKD').replace(/[\u0300-\u036f\u064B-\u065F\u0670\u0640]/g, '')
    .replace(/[أإآٱ]/g, 'ا').replace(/ة/g, 'ه').replace(/ى/g, 'ي')
    .replace(/^ال/, '').replace(/[\s'-]+/g, ' ').trim().toLowerCase();
}

/** Areas matching what was typed (English or Arabic, prefix matches first). */
export function matchAreas(query: string, limit = 8): KuwaitArea[] {
  const key = searchKey(query);
  if (!key) return KUWAIT_AREAS.slice(0, limit);
  const scored = KUWAIT_AREAS.map(area => {
    const names = [searchKey(area.en), searchKey(area.ar)];
    const score = names.some(name => name.startsWith(key)) ? 0 : names.some(name => name.includes(key)) ? 1 : 2;
    return { area, score };
  }).filter(entry => entry.score < 2);
  return scored.sort((a, b) => a.score - b.score || a.area.en.localeCompare(b.area.en)).slice(0, limit).map(e => e.area);
}
