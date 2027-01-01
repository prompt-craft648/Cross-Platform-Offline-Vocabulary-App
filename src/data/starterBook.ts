import { normalizeWordCard, type WordBook, type WordCard } from '../types/models';

export const STARTER_BOOK_ID = 'book-starter-core-30';
export const STARTER_BOOK_VERSION = 5;

export type StarterRichItem = Pick<
  WordCard,
  | 'word'
  | 'pronunciations'
  | 'meaning'
  | 'englishMeaning'
  | 'examples'
  | 'wordForms'
  | 'collocations'
  | 'derivatives'
  | 'synonyms'
>;

export const STARTER_ITEMS: StarterRichItem[] = [
  {
    word: 'record',
    pronunciations: [
      { pos: 'n.', phonetic: '/ˈrekərd/', phoneticUS: '/ˈrekərd/', phoneticUK: '/ˈrekɔːd/' },
      { pos: 'v.', phonetic: '/rɪˈkɔːrd/', phoneticUS: '/rɪˈkɔːrd/', phoneticUK: '/rɪˈkɔːd/' },
    ],
    meaning: 'n. 记录；最高纪录；唱片 v. 记录；录制',
    englishMeaning:
      'n. a written account or the best result achieved so far; v. to set down in writing or capture sound/video.',
    examples: [
      {
        en: 'Please keep a record of your daily review progress.',
        zh: '请记录下你每天的复习进度。',
      },
      {
        en: 'They plan to record the lecture for absent students.',
        zh: '他们计划把这场讲座录下来给缺席的学生看。',
      },
    ],
    wordForms: [
      { label: '复数', form: 'records' },
      { label: '过去式', form: 'recorded' },
      { label: '过去分词', form: 'recorded' },
      { label: '现在分词', form: 'recording' },
    ],
    collocations: [
      { phrase: 'break a record', meaning: '打破纪录' },
      { phrase: 'keep a record of', meaning: '记录下……' },
      { phrase: 'on the record', meaning: '公开的；正式记录在案的' },
    ],
    derivatives: [
      { word: 'recorder', pos: 'n.', meaning: '录音机；记录员' },
      { word: 'recording', pos: 'n.', meaning: '录音；录像' },
    ],
    synonyms: [
      { word: 'document', pos: 'v./n.', meaning: '记录；文献' },
      { word: 'register', pos: 'v./n.', meaning: '登记；注册表' },
      { word: 'log', pos: 'v./n.', meaning: '日志；记录' },
    ],
  },
  {
    word: 'present',
    pronunciations: [
      { pos: 'n./adj.', phonetic: '/ˈpreznt/' },
      { pos: 'v.', phonetic: '/prɪˈzent/' },
    ],
    meaning: 'n. 礼物；现在 adj. 出席的；现在的 v. 赠送；提出；展示',
    englishMeaning:
      'n. a gift or the period of time happening now; adj. being in a particular place; v. to give or show formally.',
    examples: [
      {
        en: 'She will present her findings at tomorrow’s seminar.',
        zh: '她将在明天的研讨会上展示她的研究发现。',
      },
      {
        en: 'At present, all data is stored locally on your device.',
        zh: '目前，所有数据都保存在你的本地设备上。',
      },
    ],
    wordForms: [
      { label: '复数', form: 'presents' },
      { label: '过去式', form: 'presented' },
      { label: '现在分词', form: 'presenting' },
    ],
    collocations: [
      { phrase: 'at present', meaning: '目前；眼下' },
      { phrase: 'for the present', meaning: '暂时；就目前来说' },
      { phrase: 'present sth to sb', meaning: '把某物赠予/呈交某人' },
    ],
    derivatives: [
      { word: 'presentation', pos: 'n.', meaning: '演示；报告；赠送' },
      { word: 'presence', pos: 'n.', meaning: '出席；存在' },
      { word: 'presently', pos: 'adv.', meaning: '不久；目前' },
    ],
    synonyms: [
      { word: 'gift', pos: 'n.', meaning: '礼物' },
      { word: 'current', pos: 'adj.', meaning: '当前的' },
      { word: 'demonstrate', pos: 'v.', meaning: '展示；论证' },
    ],
  },
  {
    word: 'project',
    pronunciations: [
      { pos: 'n.', phonetic: '/ˈprɑːdʒekt/', phoneticUS: '/ˈprɑːdʒekt/', phoneticUK: '/ˈprɒdʒekt/' },
      { pos: 'v.', phonetic: '/prəˈdʒekt/' },
    ],
    meaning: 'n. 项目；工程；课题 v. 预测；投射；规划',
    englishMeaning:
      'n. a planned piece of work or research; v. to estimate future figures or cast light/images onto a surface.',
    examples: [
      {
        en: 'Our team launched an offline vocabulary project this week.',
        zh: '我们团队本周启动了一个离线背单词项目。',
      },
      {
        en: 'Economists project steady growth over the next year.',
        zh: '经济学家预测明年将保持稳步增长。',
      },
    ],
    wordForms: [
      { label: '复数', form: 'projects' },
      { label: '过去式', form: 'projected' },
      { label: '现在分词', form: 'projecting' },
    ],
    collocations: [
      { phrase: 'launch a project', meaning: '启动项目' },
      { phrase: 'project onto', meaning: '投射到……上' },
    ],
    derivatives: [
      { word: 'projection', pos: 'n.', meaning: '预测；投影' },
      { word: 'projector', pos: 'n.', meaning: '投影仪' },
    ],
    synonyms: [
      { word: 'venture', pos: 'n.', meaning: '风险项目；事业' },
      { word: 'forecast', pos: 'v.', meaning: '预测；预报' },
    ],
  },
  {
    word: 'conduct',
    pronunciations: [
      { pos: 'n.', phonetic: '/ˈkɑːndʌkt/', phoneticUS: '/ˈkɑːndʌkt/', phoneticUK: '/ˈkɒndʌkt/' },
      { pos: 'v.', phonetic: '/kənˈdʌkt/' },
    ],
    meaning: 'n. 行为；举止 v. 实施；进行；引导；传导',
    englishMeaning:
      'n. the manner in which a person behaves; v. to organize and carry out an activity, or transmit heat/electricity.',
    examples: [
      {
        en: 'Her calm conduct during the interview impressed everyone.',
        zh: '她在面试中沉着冷静的举止给所有人留下了深刻印象。',
      },
      {
        en: 'They plan to conduct a memory experiment with spaced intervals.',
        zh: '他们计划用间隔重复法进行一项记忆实验。',
      },
    ],
    wordForms: [
      { label: '过去式', form: 'conducted' },
      { label: '过去分词', form: 'conducted' },
      { label: '现在分词', form: 'conducting' },
    ],
    collocations: [
      { phrase: 'conduct research', meaning: '进行研究' },
      { phrase: 'code of conduct', meaning: '行为准则' },
    ],
    derivatives: [
      { word: 'conductor', pos: 'n.', meaning: '导体；指挥；售票员' },
      { word: 'conduction', pos: 'n.', meaning: '传导' },
    ],
    synonyms: [
      { word: 'behavior', pos: 'n.', meaning: '行为；举止' },
      { word: 'carry out', pos: 'v.', meaning: '实施；执行' },
    ],
  },
  {
    word: 'progress',
    pronunciations: [
      { pos: 'n.', phonetic: '/ˈprɑːɡres/', phoneticUS: '/ˈprɑːɡres/', phoneticUK: '/ˈprəʊɡres/' },
      { pos: 'v.', phonetic: '/prəˈɡres/' },
    ],
    meaning: 'n. 进步；进展 v. 推进；进步',
    englishMeaning:
      'n. forward movement toward a goal or improvement; v. to move forward or develop gradually.',
    examples: [
      {
        en: 'Consistent daily review guarantees steady progress.',
        zh: '坚持每天复习能确保稳步进步。',
      },
      {
        en: 'Students progress much faster when they review words on schedule.',
        zh: '按计划复习单词时，学生进步得快得多。',
      },
    ],
    wordForms: [
      { label: '过去式', form: 'progressed' },
      { label: '现在分词', form: 'progressing' },
    ],
    collocations: [
      { phrase: 'make progress', meaning: '取得进步' },
      { phrase: 'in progress', meaning: '正在进行中' },
    ],
    derivatives: [
      { word: 'progressive', pos: 'adj.', meaning: '逐步的；进步的' },
      { word: 'progression', pos: 'n.', meaning: '行进；连续' },
    ],
    synonyms: [
      { word: 'advancement', pos: 'n.', meaning: '推进；进步' },
      { word: 'advance', pos: 'v.', meaning: '前进；推进' },
    ],
  },
  {
    word: 'attribute',
    pronunciations: [
      { pos: 'n.', phonetic: '/ˈætrɪbjuːt/' },
      { pos: 'v.', phonetic: '/əˈtrɪbjuːt/' },
    ],
    meaning: 'n. 属性；特质 v. 把……归因于',
    englishMeaning:
      'n. a quality or feature regarded as a characteristic of someone or something; v. to regard something as caused by.',
    examples: [
      {
        en: 'Patience is a key attribute of every successful language learner.',
        zh: '耐心是每位成功语言学习者的核心特质。',
      },
      {
        en: 'She attributes her large vocabulary to daily spaced repetition.',
        zh: '她把自己庞大的词汇量归功于每天的间隔重复。',
      },
    ],
    wordForms: [
      { label: '复数', form: 'attributes' },
      { label: '过去式', form: 'attributed' },
      { label: '现在分词', form: 'attributing' },
    ],
    collocations: [
      { phrase: 'attribute A to B', meaning: '把 A 归因于 B' },
      { phrase: 'key attribute', meaning: '核心属性；关键特质' },
    ],
    derivatives: [
      { word: 'attribution', pos: 'n.', meaning: '归因；署名' },
      { word: 'attributable', pos: 'adj.', meaning: '可归因于……的' },
    ],
    synonyms: [
      { word: 'trait', pos: 'n.', meaning: '特征；性格特点' },
      { word: 'credit', pos: 'v.', meaning: '把……归功于' },
    ],
  },
  {
    word: 'permit',
    pronunciations: [
      { pos: 'n.', phonetic: '/ˈpɜːrmɪt/', phoneticUS: '/ˈpɜːrmɪt/', phoneticUK: '/ˈpɜːmɪt/' },
      { pos: 'v.', phonetic: '/pərˈmɪt/', phoneticUS: '/pərˈmɪt/', phoneticUK: '/pəˈmɪt/' },
    ],
    meaning: 'n. 许可证；执照 v. 允许；准许',
    englishMeaning:
      'n. an official document giving authorization; v. to allow someone to do something or make possible.',
    examples: [
      {
        en: 'You need a special permit to park inside the campus.',
        zh: '在校内停车需要办理专用许可证。',
      },
      {
        en: 'Local storage permits the app to run smoothly without internet.',
        zh: '本地存储让应用无需联网也能流畅运行。',
      },
    ],
    wordForms: [
      { label: '复数', form: 'permits' },
      { label: '过去式', form: 'permitted' },
      { label: '过去分词', form: 'permitted' },
      { label: '现在分词', form: 'permitting' },
    ],
    collocations: [
      { phrase: 'time permitting', meaning: '如果时间允许' },
      { phrase: 'parking permit', meaning: '停车许可证' },
    ],
    derivatives: [
      { word: 'permission', pos: 'n.', meaning: '允许；许可' },
      { word: 'permissible', pos: 'adj.', meaning: '可允许的' },
    ],
    synonyms: [
      { word: 'allow', pos: 'v.', meaning: '允许' },
      { word: 'license', pos: 'n.', meaning: '执照；许可证' },
    ],
  },
  {
    word: 'resilient',
    pronunciations: [{ pos: 'adj.', phonetic: '/rɪˈzɪliənt/' }],
    meaning: 'adj. 有韧性的；能迅速恢复的',
    englishMeaning:
      'able to recover quickly from difficulties, stress, or setbacks, or able to spring back into shape.',
    examples: [
      {
        en: 'Children are often more resilient than adults expect.',
        zh: '孩子往往比成年人预想的更有韧性。',
      },
    ],
    wordForms: [
      { label: '比较级', form: 'more resilient' },
      { label: '最高级', form: 'most resilient' },
    ],
    collocations: [
      { phrase: 'remarkably resilient', meaning: '极具韧性的' },
      { phrase: 'resilient economy', meaning: '有抗压能力的经济' },
    ],
    derivatives: [
      { word: 'resilience', pos: 'n.', meaning: '韧性；恢复力' },
      { word: 'resiliently', pos: 'adv.', meaning: '有韧性地' },
    ],
    synonyms: [
      { word: 'tough', pos: 'adj.', meaning: '坚韧的；坚强的' },
      { word: 'adaptable', pos: 'adj.', meaning: '适应力强的' },
    ],
  },
  {
    word: 'pragmatic',
    pronunciations: [{ pos: 'adj.', phonetic: '/præɡˈmætɪk/' }],
    meaning: 'adj. 务实的；讲究实际的',
    englishMeaning:
      'dealing with things sensibly and realistically in a way based on practical rather than theoretical considerations.',
    examples: [
      {
        en: 'She took a pragmatic approach to solving the budget problem.',
        zh: '她采取了务实的方法来解决预算问题。',
      },
    ],
    wordForms: [
      { label: '比较级', form: 'more pragmatic' },
      { label: '最高级', form: 'most pragmatic' },
    ],
    collocations: [
      { phrase: 'pragmatic approach', meaning: '务实的方法' },
      { phrase: 'pragmatic solution', meaning: '切实可行的方案' },
    ],
    derivatives: [
      { word: 'pragmatism', pos: 'n.', meaning: '实用主义；务实精神' },
      { word: 'pragmatically', pos: 'adv.', meaning: '务实地' },
    ],
    synonyms: [
      { word: 'practical', pos: 'adj.', meaning: '实际的；实用的' },
      { word: 'realistic', pos: 'adj.', meaning: '现实的' },
    ],
  },
  {
    word: 'coherent',
    pronunciations: [
      { pos: 'adj.', phonetic: '/koʊˈhɪrənt/', phoneticUS: '/koʊˈhɪrənt/', phoneticUK: '/kəʊˈhɪərənt/' },
    ],
    meaning: 'adj. 连贯的；有条理的；清晰的',
    englishMeaning: 'logical, well-organized, and consistent; forming a unified whole.',
    examples: [
      {
        en: 'He presented a coherent plan for the next quarter.',
        zh: '他提出了一份条理清晰的下季度计划。',
      },
    ],
    wordForms: [
      { label: '比较级', form: 'more coherent' },
      { label: '最高级', form: 'most coherent' },
    ],
    collocations: [
      { phrase: 'coherent strategy', meaning: '连贯一致的策略' },
      { phrase: 'coherent argument', meaning: '逻辑严密的论点' },
    ],
    derivatives: [
      { word: 'coherence', pos: 'n.', meaning: '连贯性；条理性' },
      { word: 'coherently', pos: 'adv.', meaning: '连贯地' },
    ],
    synonyms: [
      { word: 'logical', pos: 'adj.', meaning: '符合逻辑的' },
      { word: 'consistent', pos: 'adj.', meaning: '一致的' },
    ],
  },
  {
    word: 'ubiquitous',
    pronunciations: [{ pos: 'adj.', phonetic: '/juːˈbɪkwɪtəs/' }],
    meaning: 'adj. 无处不在的；普遍存在的',
    englishMeaning: 'present, appearing, or found everywhere at the same time.',
    examples: [
      {
        en: 'QR codes have become ubiquitous across local shops.',
        zh: '二维码在本地商店中已经随处可见。',
      },
    ],
    wordForms: [{ label: '副词形式', form: 'ubiquitously' }],
    collocations: [
      { phrase: 'become ubiquitous', meaning: '变得随处可见' },
      { phrase: 'ubiquitous presence', meaning: '无处不在的身影' },
    ],
    derivatives: [{ word: 'ubiquity', pos: 'n.', meaning: '无处不在；普遍性' }],
    synonyms: [
      { word: 'omnipresent', pos: 'adj.', meaning: '无所不在的' },
      { word: 'pervasive', pos: 'adj.', meaning: '普遍存在的' },
    ],
  },
  {
    word: 'mitigate',
    pronunciations: [{ pos: 'v.', phonetic: '/ˈmɪtɪɡeɪt/' }],
    meaning: 'v. 减轻；缓和（不良影响）',
    englishMeaning: 'to make something harmful, unpleasant, or bad less severe or painful.',
    examples: [
      {
        en: 'Early preparation helps mitigate the risk of forgetting.',
        zh: '提前准备有助于降低遗忘的风险。',
      },
    ],
    wordForms: [
      { label: '过去式', form: 'mitigated' },
      { label: '过去分词', form: 'mitigated' },
      { label: '现在分词', form: 'mitigating' },
    ],
    collocations: [
      { phrase: 'mitigate the risk', meaning: '降低风险' },
      { phrase: 'mitigate the impact', meaning: '减轻影响' },
    ],
    derivatives: [
      { word: 'mitigation', pos: 'n.', meaning: '缓和；减轻' },
      { word: 'mitigating', pos: 'adj.', meaning: '减轻罪责的；起缓和作用的' },
    ],
    synonyms: [
      { word: 'alleviate', pos: 'v.', meaning: '缓解' },
      { word: 'ease', pos: 'v.', meaning: '减轻；缓和' },
    ],
  },
  {
    word: 'scrutinize',
    pronunciations: [{ pos: 'v.', phonetic: '/ˈskruːtɪnaɪz/' }],
    meaning: 'v. 仔细检查；细看；审视',
    englishMeaning: 'to examine or inspect something closely and thoroughly.',
    examples: [
      {
        en: 'The auditors will scrutinize every expense report.',
        zh: '审计人员将仔细审查每一份报销单。',
      },
    ],
    wordForms: [
      { label: '过去式', form: 'scrutinized' },
      { label: '现在分词', form: 'scrutinizing' },
    ],
    collocations: [
      { phrase: 'scrutinize carefully', meaning: '仔细审视' },
      { phrase: 'under scrutiny', meaning: '在严密审查之下' },
    ],
    derivatives: [{ word: 'scrutiny', pos: 'n.', meaning: '细查；监视' }],
    synonyms: [
      { word: 'inspect', pos: 'v.', meaning: '检查；视察' },
      { word: 'examine', pos: 'v.', meaning: '细查；检验' },
    ],
  },
  {
    word: 'eloquent',
    pronunciations: [{ pos: 'adj.', phonetic: '/ˈeləkwənt/' }],
    meaning: 'adj. 雄辩的；有说服力的；流利动人的',
    englishMeaning: 'fluent, persuasive, and expressive in speaking or writing.',
    examples: [
      {
        en: 'She delivered an eloquent speech at the graduation ceremony.',
        zh: '她在毕业典礼上发表了一场极富感染力的演讲。',
      },
    ],
    wordForms: [
      { label: '比较级', form: 'more eloquent' },
      { label: '最高级', form: 'most eloquent' },
    ],
    collocations: [
      { phrase: 'eloquent speech', meaning: '精彩的演讲' },
      { phrase: 'eloquent silence', meaning: '此时无声胜有声' },
    ],
    derivatives: [
      { word: 'eloquence', pos: 'n.', meaning: '雄辩；口才' },
      { word: 'eloquently', pos: 'adv.', meaning: '雄辩地' },
    ],
    synonyms: [
      { word: 'articulate', pos: 'adj.', meaning: '表达清晰的' },
      { word: 'persuasive', pos: 'adj.', meaning: '有说服力的' },
    ],
  },
  {
    word: 'tentative',
    pronunciations: [{ pos: 'adj.', phonetic: '/ˈtentətɪv/' }],
    meaning: 'adj. 暂定的；试探性的；犹豫不决的',
    englishMeaning: 'not certain or fixed; provisional, or done without full confidence.',
    examples: [
      {
        en: 'We made a tentative agreement to meet on Friday.',
        zh: '我们暂定于周五碰面。',
      },
    ],
    wordForms: [{ label: '副词形式', form: 'tentatively' }],
    collocations: [
      { phrase: 'tentative plan', meaning: '初步计划；暂定方案' },
      { phrase: 'tentative step', meaning: '试探性的一步' },
    ],
    derivatives: [{ word: 'tentatively', pos: 'adv.', meaning: '试探性地；暂时地' }],
    synonyms: [
      { word: 'provisional', pos: 'adj.', meaning: '临时的；暂定的' },
      { word: 'preliminary', pos: 'adj.', meaning: '初步的' },
    ],
  },
  {
    word: 'catalyst',
    pronunciations: [{ pos: 'n.', phonetic: '/ˈkætəlɪst/' }],
    meaning: 'n. 催化剂；促使变化的人或事',
    englishMeaning:
      'a person or thing that precipitates an event or change, or a substance that speeds up a chemical reaction.',
    examples: [
      {
        en: 'The new library became a catalyst for community learning.',
        zh: '新图书馆成了促进社区学习的催化剂。',
      },
    ],
    wordForms: [{ label: '复数', form: 'catalysts' }],
    collocations: [
      { phrase: 'act as a catalyst', meaning: '起到催化作用' },
      { phrase: 'catalyst for change', meaning: '变革的催化剂' },
    ],
    derivatives: [
      { word: 'catalyze', pos: 'v.', meaning: '催化；促进' },
      { word: 'catalytic', pos: 'adj.', meaning: '起催化作用的' },
    ],
    synonyms: [
      { word: 'spark', pos: 'n.', meaning: '火花；诱因' },
      { word: 'stimulus', pos: 'n.', meaning: '刺激物；促进因素' },
    ],
  },
  {
    word: 'versatile',
    pronunciations: [
      { pos: 'adj.', phonetic: '/ˈvɜːrsətl/', phoneticUS: '/ˈvɜːrsətl/', phoneticUK: '/ˈvɜːsətaɪl/' },
    ],
    meaning: 'adj. 多才多艺的；多用途的；通用的',
    englishMeaning: 'able to adapt or be adapted to many different functions or activities.',
    examples: [
      {
        en: 'A plain CSV file is a remarkably versatile wordbook format.',
        zh: '普通的 CSV 文件是一种非常通用的词书格式。',
      },
    ],
    wordForms: [
      { label: '比较级', form: 'more versatile' },
      { label: '最高级', form: 'most versatile' },
    ],
    collocations: [
      { phrase: 'versatile tool', meaning: '多功能工具' },
      { phrase: 'versatile talent', meaning: '多面手；全能人才' },
    ],
    derivatives: [{ word: 'versatility', pos: 'n.', meaning: '多才多艺；多功能性' }],
    synonyms: [
      { word: 'adaptable', pos: 'adj.', meaning: '适应性强的' },
      { word: 'flexible', pos: 'adj.', meaning: '灵活的' },
    ],
  },
  {
    word: 'alleviate',
    pronunciations: [{ pos: 'v.', phonetic: '/əˈliːvieɪt/' }],
    meaning: 'v. 缓解；减轻（痛苦、压力、困难）',
    englishMeaning: 'to make suffering, deficiency, or a problem less severe.',
    examples: [
      {
        en: 'Spaced review helps alleviate cramming stress before exams.',
        zh: '间隔复习有助于缓解考前临时抱佛脚的压力。',
      },
    ],
    wordForms: [
      { label: '过去式', form: 'alleviated' },
      { label: '现在分词', form: 'alleviating' },
    ],
    collocations: [
      { phrase: 'alleviate pressure', meaning: '缓解压力' },
      { phrase: 'alleviate pain', meaning: '减轻疼痛' },
    ],
    derivatives: [{ word: 'alleviation', pos: 'n.', meaning: '缓和；减轻' }],
    synonyms: [
      { word: 'relieve', pos: 'v.', meaning: '缓解；解除' },
      { word: 'mitigate', pos: 'v.', meaning: '减轻' },
    ],
  },
  {
    word: 'ambiguous',
    pronunciations: [{ pos: 'adj.', phonetic: '/æmˈbɪɡjuəs/' }],
    meaning: 'adj. 模棱两可的；含糊不清的',
    englishMeaning: 'open to more than one interpretation; having an unclear or double meaning.',
    examples: [
      {
        en: 'The instructions were too ambiguous to follow directly.',
        zh: '这些说明太含糊了，没法直接照做。',
      },
    ],
    wordForms: [
      { label: '比较级', form: 'more ambiguous' },
      { label: '反义词', form: 'unambiguous' },
    ],
    collocations: [
      { phrase: 'ambiguous wording', meaning: '模棱两可的措辞' },
      { phrase: 'remain ambiguous', meaning: '保持态度不明朗' },
    ],
    derivatives: [
      { word: 'ambiguity', pos: 'n.', meaning: '歧义；含糊' },
      { word: 'ambiguously', pos: 'adv.', meaning: '含糊地' },
    ],
    synonyms: [
      { word: 'vague', pos: 'adj.', meaning: '模糊的' },
      { word: 'obscure', pos: 'adj.', meaning: '晦涩的' },
    ],
  },
  {
    word: 'candid',
    pronunciations: [{ pos: 'adj.', phonetic: '/ˈkændɪd/' }],
    meaning: 'adj. 坦率的；直爽的；抓拍的',
    englishMeaning: 'truthful and straightforward; frank and open in speech.',
    examples: [
      {
        en: 'Thank you for your candid feedback on the draft.',
        zh: '感谢你对这份草稿提出的坦率反馈。',
      },
    ],
    wordForms: [{ label: '副词形式', form: 'candidly' }],
    collocations: [
      { phrase: 'to be candid', meaning: '坦白说' },
      { phrase: 'candid feedback', meaning: '坦率的反馈' },
    ],
    derivatives: [
      { word: 'candor', pos: 'n.', meaning: '坦白；直率' },
      { word: 'candidly', pos: 'adv.', meaning: '坦率地' },
    ],
    synonyms: [
      { word: 'frank', pos: 'adj.', meaning: '坦白的' },
      { word: 'forthright', pos: 'adj.', meaning: '直截了当的' },
    ],
  },
  {
    word: 'concise',
    pronunciations: [{ pos: 'adj.', phonetic: '/kənˈsaɪs/' }],
    meaning: 'adj. 简明扼要的；简洁的',
    englishMeaning: 'giving a lot of information clearly and in a few words; brief but comprehensive.',
    examples: [
      {
        en: 'Keep each flashcard definition concise and easy to scan.',
        zh: '让每张词卡的释义保持简明扼要、一目了然。',
      },
    ],
    wordForms: [
      { label: '比较级', form: 'more concise' },
      { label: '最高级', form: 'most concise' },
    ],
    collocations: [
      { phrase: 'concise summary', meaning: '简明的总结' },
      { phrase: 'clear and concise', meaning: '清晰简洁' },
    ],
    derivatives: [
      { word: 'conciseness', pos: 'n.', meaning: '简洁；简明' },
      { word: 'concisely', pos: 'adv.', meaning: '简明地' },
    ],
    synonyms: [
      { word: 'succinct', pos: 'adj.', meaning: '简练的' },
      { word: 'brief', pos: 'adj.', meaning: '简短的' },
    ],
  },
  {
    word: 'diligent',
    pronunciations: [{ pos: 'adj.', phonetic: '/ˈdɪlɪdʒənt/' }],
    meaning: 'adj. 勤奋的；孜孜不倦的',
    englishMeaning: "having or showing care and conscientiousness in one's work or duties.",
    examples: [
      {
        en: 'Diligent daily review builds lasting memory.',
        zh: '坚持不懈的日常复习能建立长久记忆。',
      },
    ],
    wordForms: [{ label: '副词形式', form: 'diligently' }],
    collocations: [
      { phrase: 'diligent effort', meaning: '不懈的努力' },
      { phrase: 'diligent student', meaning: '勤奋的学生' },
    ],
    derivatives: [
      { word: 'diligence', pos: 'n.', meaning: '勤奋；用功' },
      { word: 'diligently', pos: 'adv.', meaning: '勤勉地' },
    ],
    synonyms: [
      { word: 'industrious', pos: 'adj.', meaning: '勤劳的' },
      { word: 'assiduous', pos: 'adj.', meaning: '刻苦的' },
    ],
  },
  {
    word: 'ephemeral',
    pronunciations: [{ pos: 'adj.', phonetic: '/ɪˈfemərəl/' }],
    meaning: 'adj. 短暂的；瞬息的；朝生暮死的',
    englishMeaning: 'lasting for only a very short time.',
    examples: [
      {
        en: 'Trends on social media are often ephemeral.',
        zh: '社交媒体上的潮流往往转瞬即逝。',
      },
    ],
    wordForms: [{ label: '副词形式', form: 'ephemerally' }],
    collocations: [
      { phrase: 'ephemeral fame', meaning: '昙花一现的名声' },
      { phrase: 'ephemeral beauty', meaning: '转瞬即逝的美' },
    ],
    derivatives: [{ word: 'ephemerality', pos: 'n.', meaning: '短暂性' }],
    synonyms: [
      { word: 'fleeting', pos: 'adj.', meaning: '飞逝的；短暂的' },
      { word: 'transient', pos: 'adj.', meaning: '短暂的；暂时的' },
    ],
  },
  {
    word: 'feasible',
    pronunciations: [{ pos: 'adj.', phonetic: '/ˈfiːzəbl/' }],
    meaning: 'adj. 可行的；行得通的',
    englishMeaning: 'possible and practical to do easily or conveniently.',
    examples: [
      {
        en: 'Running the app offline on any device is completely feasible.',
        zh: '让这个应用在任何设备上离线运行是完全可行的。',
      },
    ],
    wordForms: [{ label: '反义词', form: 'infeasible' }],
    collocations: [
      { phrase: 'economically feasible', meaning: '经济上可行的' },
      { phrase: 'technically feasible', meaning: '技术上可行的' },
    ],
    derivatives: [
      { word: 'feasibility', pos: 'n.', meaning: '可行性' },
      { word: 'feasibly', pos: 'adv.', meaning: '可行地' },
    ],
    synonyms: [
      { word: 'viable', pos: 'adj.', meaning: '切实可行的' },
      { word: 'achievable', pos: 'adj.', meaning: '可实现的' },
    ],
  },
  {
    word: 'incentive',
    pronunciations: [{ pos: 'n.', phonetic: '/ɪnˈsentɪv/' }],
    meaning: 'n. 激励；动机；刺激',
    englishMeaning: 'a thing that motivates or encourages someone to do something.',
    examples: [
      {
        en: 'Visible progress is a great incentive to keep studying.',
        zh: '看得见的进步是坚持学习的巨大动力。',
      },
    ],
    wordForms: [{ label: '复数', form: 'incentives' }],
    collocations: [
      { phrase: 'provide an incentive', meaning: '提供激励' },
      { phrase: 'financial incentive', meaning: '经济激励' },
    ],
    derivatives: [{ word: 'incentivize', pos: 'v.', meaning: '激励；刺激' }],
    synonyms: [
      { word: 'motivation', pos: 'n.', meaning: '动力；积极性' },
      { word: 'inducement', pos: 'n.', meaning: '诱因；动机' },
    ],
  },
  {
    word: 'lucid',
    pronunciations: [{ pos: 'adj.', phonetic: '/ˈluːsɪd/' }],
    meaning: 'adj. 清晰的；易懂的；神志清醒的',
    englishMeaning: 'expressed clearly and easy to understand; showing clear thinking.',
    examples: [
      {
        en: 'The textbook gives a lucid explanation of grammar rules.',
        zh: '这本教材对语法规则给出了清晰易懂的解释。',
      },
    ],
    wordForms: [{ label: '副词形式', form: 'lucidly' }],
    collocations: [
      { phrase: 'lucid explanation', meaning: '清晰的解释' },
      { phrase: 'lucid interval', meaning: '神志清醒的间隙' },
    ],
    derivatives: [
      { word: 'lucidity', pos: 'n.', meaning: '清晰；明朗' },
      { word: 'lucidly', pos: 'adv.', meaning: '清晰地' },
    ],
    synonyms: [
      { word: 'clear', pos: 'adj.', meaning: '清楚的' },
      { word: 'intelligible', pos: 'adj.', meaning: '可理解的' },
    ],
  },
  {
    word: 'meticulous',
    pronunciations: [{ pos: 'adj.', phonetic: '/məˈtɪkjələs/' }],
    meaning: 'adj. 一丝不苟的；极其细致的',
    englishMeaning: 'showing great attention to detail; very careful and precise.',
    examples: [
      {
        en: 'She kept meticulous notes on every experiment.',
        zh: '她对每一次实验都做了极其细致的记录。',
      },
    ],
    wordForms: [{ label: '副词形式', form: 'meticulously' }],
    collocations: [
      { phrase: 'meticulous attention to detail', meaning: '对细节的一丝不苟' },
      { phrase: 'meticulous planning', meaning: '周密的计划' },
    ],
    derivatives: [
      { word: 'meticulously', pos: 'adv.', meaning: '细致入微地' },
      { word: 'meticulousness', pos: 'n.', meaning: '一丝不苟' },
    ],
    synonyms: [
      { word: 'thorough', pos: 'adj.', meaning: '彻底的；周密的' },
      { word: 'scrupulous', pos: 'adj.', meaning: '审慎细致的' },
    ],
  },
  {
    word: 'nuance',
    pronunciations: [
      { pos: 'n.', phonetic: '/ˈnuːɑːns/', phoneticUS: '/ˈnuːɑːns/', phoneticUK: '/ˈnjuːɑːns/' },
    ],
    meaning: 'n. 细微差别；微妙之处',
    englishMeaning: 'a subtle difference in or shade of meaning, expression, or sound.',
    examples: [
      {
        en: 'English-to-English definitions help you catch the nuance of each word.',
        zh: '英英释义能帮你体会每个单词的细微差别。',
      },
    ],
    wordForms: [{ label: '复数', form: 'nuances' }],
    collocations: [
      { phrase: 'subtle nuance', meaning: '细微差别' },
      { phrase: 'nuance of meaning', meaning: '语义上的微妙差异' },
    ],
    derivatives: [{ word: 'nuanced', pos: 'adj.', meaning: '有细微差别的；富有层次的' }],
    synonyms: [
      { word: 'subtlety', pos: 'n.', meaning: '微妙之处' },
      { word: 'shade', pos: 'n.', meaning: '细微差异' },
    ],
  },
  {
    word: 'subtle',
    pronunciations: [{ pos: 'adj.', phonetic: '/ˈsʌtl/' }],
    meaning: 'adj. 微妙的；不易察觉的；精妙的',
    englishMeaning: 'so delicate or precise as to be difficult to analyze or describe.',
    examples: [
      {
        en: 'There is a subtle difference between these two synonyms.',
        zh: '这两个近义词之间存在着微妙的差异。',
      },
    ],
    wordForms: [
      { label: '比较级', form: 'subtler' },
      { label: '最高级', form: 'subtlest' },
    ],
    collocations: [
      { phrase: 'subtle difference', meaning: '微妙差异' },
      { phrase: 'subtle hint', meaning: '委婉的暗示' },
    ],
    derivatives: [
      { word: 'subtlety', pos: 'n.', meaning: '微妙；精妙' },
      { word: 'subtly', pos: 'adv.', meaning: '微妙地' },
    ],
    synonyms: [
      { word: 'delicate', pos: 'adj.', meaning: '精微的；微妙的' },
      { word: 'understated', pos: 'adj.', meaning: '含蓄的' },
    ],
  },
  {
    word: 'tangible',
    pronunciations: [{ pos: 'adj.', phonetic: '/ˈtændʒəbl/' }],
    meaning: 'adj. 有形的；切实可见的；可触摸的',
    englishMeaning: 'perceptible by touch; clear and definite, real rather than imaginary.',
    examples: [
      {
        en: 'Regular practice brings tangible improvements in vocabulary.',
        zh: '规律的练习能带来切实可见的词汇量提升。',
      },
    ],
    wordForms: [{ label: '反义词', form: 'intangible' }],
    collocations: [
      { phrase: 'tangible results', meaning: '实实在在的成果' },
      { phrase: 'tangible benefits', meaning: '切实的益处' },
    ],
    derivatives: [
      { word: 'tangibility', pos: 'n.', meaning: '有形性；可触知性' },
      { word: 'tangibly', pos: 'adv.', meaning: '切实地' },
    ],
    synonyms: [
      { word: 'concrete', pos: 'adj.', meaning: '具体的；实在的' },
      { word: 'palpable', pos: 'adj.', meaning: '可感知的；明显的' },
    ],
  },
];

export function createStarterData(now: number = Date.now()): {
  book: WordBook;
  words: WordCard[];
} {
  const book: WordBook = {
    id: STARTER_BOOK_ID,
    name: '示例词书 · 高频核心 30 词',
    description:
      '含多词性读音、英英释义、双语例句、词形变化、固定搭配、派生词与近义词。',
    createdAt: now,
    updatedAt: now,
  };

  const words: WordCard[] = STARTER_ITEMS.map((item, idx) =>
    normalizeWordCard({
      id: `starter-${idx + 1}`,
      bookId: STARTER_BOOK_ID,
      word: item.word,
      pronunciations: item.pronunciations,
      meaning: item.meaning,
      englishMeaning: item.englishMeaning,
      examples: item.examples,
      wordForms: item.wordForms,
      collocations: item.collocations,
      derivatives: item.derivatives,
      synonyms: item.synonyms,
      status: 'new',
      intervalDays: 0,
      reps: 0,
      lapses: 0,
      nextReviewDate: null,
      learnedDate: null,
      lastReviewedAt: null,
      createdAt: now + idx,
    })
  );

  return { book, words };
}
