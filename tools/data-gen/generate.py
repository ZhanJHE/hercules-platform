#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Hercules 测试数据库生成器（学期模型版，2026-09 重构）。

用途
----
为《开发文档/测试数据生成.md》所述参数生成一套确定性的测试数据，
输出 UTF-8 TSV（首行表头、\\t 分隔），由 hercules-application 的 TestDataSeeder
（hercules.testdata.seed=true）导入 MySQL。

参数（固定，见测试数据生成.md 第 3 节）
--------------------------------------
- 学生 2000（4 个年级 × 500，学号 = 入学年 + 4 位序号；保留 20240001~20240004 与演示夹具不冲突）
- 教师 100、院系 4、专业 9、目录课程 150（学分分布 {1,1.5,2,2.5,3,3.5,4}，均值精确 2.5）
- 学期 8（固定校历，选课窗口 [enroll_start, enroll_end] 为「当前学期」判定依据）
- 每学期开课班次 170（150 门 × 1 + 热门课 20 门 × 第 2 班次），容量 [60,200] 每学期均值精确 120
- 每生每学期 ≤ 25 学分、约 8 门；选课约 13 万行（enrolled 由实际选课行反推，恒 ≤ 容量）
- 先修课为目录 id 数组，学生选课按「先修 ⊆ 已修」约束，数据自洽

不变量（生成结束打印校验）
--------------------------
1. 学分分布权重 [8,10,18,26,18,12,8]%，150 门合计学分 = 375（均值 2.5）
2. 每学期班次数 170、容量合计 170×120 = 20400、供给（容量×学分）≥ 50000
3. enrolled 恒 ≤ capacity；同一班次 enrolled = 引用它的选课行数
4. 每生每学期学分 ≤ 25；同一课程跨学期不重复选；同学期不选同 day+block 冲突课
5. 先修自洽：先修目录 id 必在学生「更早学期」已修集合中
6. 教师不超排：同一学期同一教师至多一个班次占同一 day+block 槽位
7. 学号不占用保留号 20240001~20240004
8. 与 data.sql 夹具零冲突：院系/专业/学期-1 与夹具同实体（INSERT IGNORE 夹具行优先），
   教师/学生/课程/班次从偏移段起步，主键与唯一键（含 uk_sem_course_section、uk_teacher_no）不撞夹具
9. 引用完整性：班次→课程/学期/教师、选课→班次/学号 全部命中（无悬空引用）

依赖：仅 Python 标准库（random/csv 手写 TSV 写出），固定种子 42，可复现。
"""

from __future__ import annotations

import os
import random
from datetime import datetime, timedelta

# ===== 固定参数 =====
SEED = 42
STUDENT_COUNT = 2000
TEACHER_COUNT = 100
COURSE_COUNT = 150
SEMESTER_COUNT = 8
GRADE_YEARS = [2023, 2024, 2025, 2026]          # 4 个在读年级
STUDENTS_PER_GRADE = 500
CREDIT_VALUES = [1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0]
CREDIT_WEIGHTS = [8, 10, 18, 26, 18, 12, 8]     # %（均值 2.52 → 微调至 2.5）
CREDIT_CAP = 25                                  # 每生每学期学分上限
COURSES_PER_STUDENT = (7, 9)                     # 每学期目标选课数区间
SECOND_SECTION_COUNT = 20                        # 每学期开第 2 班次的热门课数量
CAPACITY_MIN, CAPACITY_MAX = 60, 200             # 班次容量区间（每学期均值 120）
RESERVED_STUDENT_NOS = {20240001, 20240002, 20240003, 20240004}  # 演示夹具占用学号

# ===== 与 data.sql 演示夹具的 id/编码 共存规则 =====
# 夹具已占用：院系 id 1~4（编码 CS/MA/PE/HS）、专业 id 1~9（编码 CS01..SO01）、
# 学期 id 1（编码 2025-2026-1）、教师 id 1~20（教师号 T001~T020）、学生 id 1~4、目录课 id 1~50、班次 id 1~50。
# 生成器约定（见《测试数据生成.md》§八）：
#   · 院系/专业/学期-1 与夹具是同一实体，引用夹具 id（TestDataSeeder 用 INSERT IGNORE，夹具行优先，不会重复插入）；
#   · 教师 id 101~200、教师号 T101~T200；学生 id 101~2100（学号再跳过保留号）；
#   · 目录课 id 1001~1150；班次 id 10001~11360；学期 2~8 id 102~108。
ID_BASE_TEACHER = 100        # 101..200
ID_BASE_STUDENT = 100        # 101..2100
ID_BASE_COURSE = 1000        # 1001..1150
ID_BASE_OFFERING = 10000     # 10000..11359
# 学期 id：第 1 学期复用夹具 id 1（同实体），第 2~8 学期 102..108
SEM_ID = {1: 1} | {i: 100 + i for i in range(2, SEMESTER_COUNT + 1)}

# 输出目录：脚本同目录下的 output/（与脚本位置解耦，可在任意 cwd 运行）
OUTPUT_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "output")

# ===== 固定校历（8 个学期；选课窗口为「当前学期」判定依据，与系统时间无关）=====
SEMESTERS = [
    # (semester_code, semester_name, year_label, term_no, start, end, enroll_start, enroll_end)
    ("2025-2026-1", "2025-2026学年第一学期", "2025-2026", 1, "2025-09-01", "2026-01-16", "2025-08-25 08:00:00", "2026-01-10 23:59:59"),
    ("2025-2026-2", "2025-2026学年第二学期", "2025-2026", 2, "2026-02-23", "2026-06-26", "2026-02-16 08:00:00", "2026-06-20 23:59:59"),
    ("2026-2027-1", "2026-2027学年第一学期", "2026-2027", 1, "2026-08-31", "2027-01-15", "2026-08-24 08:00:00", "2027-01-09 23:59:59"),
    ("2026-2027-2", "2026-2027学年第二学期", "2026-2027", 2, "2027-02-22", "2027-06-25", "2027-02-15 08:00:00", "2027-06-19 23:59:59"),
    ("2027-2028-1", "2027-2028学年第一学期", "2027-2028", 1, "2027-08-30", "2028-01-14", "2027-08-23 08:00:00", "2028-01-08 23:59:59"),
    ("2027-2028-2", "2027-2028学年第二学期", "2027-2028", 2, "2028-02-21", "2028-06-23", "2028-02-14 08:00:00", "2028-06-17 23:59:59"),
    ("2028-2029-1", "2028-2029学年第一学期", "2028-2029", 1, "2028-08-28", "2029-01-12", "2028-08-21 08:00:00", "2029-01-06 23:59:59"),
    ("2028-2029-2", "2028-2029学年第二学期", "2028-2029", 2, "2029-02-19", "2029-06-22", "2029-02-12 08:00:00", "2029-06-16 23:59:59"),
]

# 时段块（节次组合）：5 个不重叠块
SECTION_BLOCKS = [(1, 2), (3, 4), (5, 6), (7, 8), (9, 10)]

# ===== 院系/专业 =====
DEPARTMENTS = [
    (1, "CS", "计算机学院"),
    (2, "MA", "数学学院"),
    (3, "PE", "物理与电子学院"),
    (4, "HS", "人文社会科学学院"),
]
MAJORS = [
    (1, "CS01", "计算机科学与技术", 1, 160),
    (2, "SE01", "软件工程", 1, 160),
    (3, "AI01", "人工智能", 1, 160),
    (4, "MA01", "数学与应用数学", 2, 160),
    (5, "ST01", "统计学", 2, 160),
    (6, "EE01", "电子信息工程", 3, 160),
    (7, "PH01", "应用物理学", 3, 160),
    (8, "CN01", "汉语言文学", 4, 150),
    (9, "SO01", "社会学", 4, 150),
]

# 课程名生成素材：30 主题 × 10 后缀，确定性取 150
COURSE_TOPICS = ["计算机", "软件工程", "数据科学", "人工智能", "网络安全", "信息系统", "数学分析", "高等代数", "概率统计", "离散数学",
                 "大学物理", "电子电路", "通信原理", "自动控制", "机械设计", "材料科学", "有机化学", "生物技术", "医学基础", "经济学原理",
                 "管理学", "会计学", "金融学", "法学导论", "新闻传播", "英语读写", "艺术设计", "体育健康", "中国历史", "哲学思想"]
COURSE_SUFFIXES = ["导论", "基础", "原理", "应用", "实践", "进阶", "专题", "前沿", "概论", "方法"]
# 课程前缀（编码用）与所属院系、类别
COURSE_PREFIX_DEPT = {
    "CS": (1, "专业核心"), "SE": (1, "专业核心"), "AI": (1, "专业核心"), "DS": (1, "专业核心"),
    "MA": (2, "公共基础"), "ST": (2, "公共基础"),
    "PH": (3, "专业基础"), "EE": (3, "专业基础"), "CE": (3, "专业基础"),
    "HS": (4, "通识选修"), "EC": (4, "通识选修"), "LA": (4, "通识选修"),
}
PREFIX_CYCLE = ["CS", "SE", "AI", "DS", "MA", "ST", "PH", "EE", "CE", "HS", "EC", "LA"]

# ===== 大纲差异化素材（RAG 语料，2026-09 RAG 阶段新增）=====
# 每个主题 4 句差异化描述（学习目标/内容模块/典型应用/课程特色），与后缀定位句组合，
# 使 150 门课的大纲正文（syllabus_text）语义上可区分，供向量检索作为推荐依据。
TOPIC_DETAILS = {
    "计算机": ("掌握计算机系统的基本组成、工作原理与常用软件工具的使用方法",
               "计算机组成、操作系统、办公软件与程序设计入门",
               "面向日常办公、数据处理与信息管理场景",
               "强调软硬件贯通与动手实操，配套机房上机实验"),
    "软件工程": ("理解软件生命周期与工程化开发方法，具备小型软件项目的需求分析与实现能力",
                 "需求分析、设计建模、编码规范、测试与项目管理",
                 "面向信息系统开发与软件项目管理场景",
                 "以团队项目贯穿全程，模拟真实研发流程"),
    "数据科学": ("掌握数据采集、清洗、分析与可视化的完整流程，能基于数据做出业务判断",
                 "数据采集、统计分析、机器学习基础与可视化呈现",
                 "面向商业分析、运营决策与科研数据处理场景",
                 "突出真实数据集练习，训练数据思维"),
    "人工智能": ("理解机器学习与深度学习的基本原理，能使用主流框架完成简单智能任务",
                 "机器学习、神经网络、自然语言处理与计算机视觉基础",
                 "面向智能推荐、图像识别与对话系统等场景",
                 "兼顾算法原理与工程落地，配备小型实训项目"),
    "网络安全": ("掌握网络攻击与防御的基本原理，树立安全合规意识，能识别常见安全威胁",
                 "密码学基础、网络攻防、系统安全与安全运维",
                 "面向企业安全防护、渗透测试与合规审计场景",
                 "攻防演练沙箱环境实训，强化安全意识"),
    "信息系统": ("理解信息系统规划、建设与运营管理，能分析信息系统的业务价值",
                 "信息系统架构、业务流程再造、数据管理与系统运维",
                 "面向企业信息化建设与数字化转型升级场景",
                 "结合真实企业案例讲解系统选型与实施"),
    "数学分析": ("掌握极限、连续、微分与积分的严格理论，培养抽象分析与论证能力",
                 "实数理论、数列极限、一元与多元微积分、级数",
                 "为后续工程与科学计算提供理论支撑",
                 "注重严谨证明训练，配套习题研讨课"),
    "高等代数": ("掌握线性空间、线性变换与矩阵理论，具备代数结构的抽象思维",
                 "行列式、矩阵、线性方程组、特征值与二次型",
                 "面向数据建模、图像处理与工程计算场景",
                 "强调代数结构与几何直观的双向贯通"),
    "概率统计": ("掌握概率论与数理统计的基本方法，能对随机现象进行建模与推断",
                 "随机变量、分布理论、参数估计、假设检验与回归",
                 "面向实验数据分析、质量管控与决策支持场景",
                 "以真实数据案例驱动统计方法的学习"),
    "离散数学": ("掌握集合、逻辑、图论与代数系统等离散结构，为计算机科学提供数学基础",
                 "数理逻辑、集合论、图论、组合数学与关系",
                 "面向算法设计、数据库理论与程序验证场景",
                 "结合计算机问题讲解抽象数学概念"),
    "大学物理": ("掌握力学、电磁学与热学的基本规律，培养物理建模与实验能力",
                 "质点力学、电磁场、波动与热力学基础",
                 "面向工程技术的物理原理分析与实验测量场景",
                 "理论讲授与演示实验相结合，注重物理直觉"),
    "电子电路": ("掌握模拟与数字电路的基本分析与设计方法，能搭建与调试简单电路",
                 "半导体器件、放大电路、逻辑门与组合时序电路",
                 "面向电子系统设计与嵌入式硬件开发场景",
                 "配套面包板与仿真软件实验，训练电路调试能力"),
    "通信原理": ("理解信息传输的基本理论与技术，掌握模拟与数字通信系统原理",
                 "信号与系统、调制解调、信道编码与多址技术",
                 "面向移动通信、光纤通信与物联网传输场景",
                 "结合 5G 与物联网最新进展讲解经典理论"),
    "自动控制": ("掌握控制系统建模、分析与校正方法，能设计满足性能指标的控制系统",
                 "传递函数、稳定性判据、频域分析与 PID 校正",
                 "面向工业过程控制与机器人运动控制场景",
                 "以 MATLAB 仿真贯穿课程，验证控制效果"),
    "机械设计": ("掌握常用机构与零件的设计方法，能完成简单机械系统的方案设计",
                 "机构运动学、强度计算、传动装置与公差配合",
                 "面向产品结构设计与智能制造装备开发场景",
                 "以减速器设计为综合案例，训练工程制图能力"),
    "材料科学": ("理解材料结构-性能-工艺之间的关系，能进行材料的初步选用与改性",
                 "晶体结构、相图、力学性能与热处理工艺",
                 "面向新材料研发、材料检测与失效分析场景",
                 "实验教学覆盖金相观察与力学性能测试"),
    "有机化学": ("掌握有机化合物的结构、性质与反应规律，具备基本的合成与分析能力",
                 "烷烃烯烃、芳香化合物、官能团反应与波谱解析",
                 "面向药物合成、材料化学与食品检测场景",
                 "反应机理与合成路线并重，配套安全实验规范"),
    "生物技术": ("理解基因工程与细胞工程的基本原理，了解生物技术产业的应用",
                 "分子生物学基础、基因操作、发酵工程与生物安全",
                 "面向生物医药、农业育种与环保治理场景",
                 "介绍 CRISPR 等前沿技术及其伦理边界"),
    "医学基础": ("掌握人体结构与功能的基本知识，理解常见疾病的发病与防治原则",
                 "解剖学基础、生理学、病理学与药理学概论",
                 "面向健康管理、医学信息与公共卫生场景",
                 "以案例为线索组织知识，贴近健康生活实际"),
    "经济学原理": ("掌握供求、市场与宏观经济的基本模型，能分析常见经济现象",
                   "供求理论、市场结构、国民收入与货币政策",
                   "面向经济分析、商业决策与政策评估场景",
                   "用生活案例与新闻事件解释抽象模型"),
    "管理学": ("理解计划、组织、领导与控制的基本职能，具备团队管理意识",
               "管理思想、组织设计、领导力与绩效管理",
               "面向企业运营、项目管理与组织变革场景",
               "情景模拟与小组研讨相结合，训练管理决策"),
    "会计学": ("掌握会计要素、记账方法与报表编制，能读懂企业财务信息",
               "会计循环、资产核算、成本计算与财务报表分析",
               "面向企业财务核算、审计与投资分析场景",
               "以典型企业业务为贯穿案例，手工做账与软件并用"),
    "金融学": ("理解货币、信用与金融市场运行机制，掌握投资与风险基本概念",
               "货币银行、证券市场、公司金融与风险管理",
               "面向投资理财、银行信贷与金融科技场景",
               "结合宏观新闻与市场数据讲解金融逻辑"),
    "法学导论": ("了解法律体系与部门法基本框架，树立法治观念与权利意识",
                 "法理学基础、宪法、民法与刑法概论",
                 "面向合同审查、合规经营与公民维权场景",
                 "以真实判例研讨培养法律思维"),
    "新闻传播": ("理解新闻采编与传播规律，掌握新媒体内容生产的基本方法",
                 "新闻理论、采访写作、媒介经营与舆情分析",
                 "面向媒体运营、企业宣传与公共传播场景",
                 "融媒体实训室实操，产出可发布的作品"),
    "英语读写": ("提升学术英语阅读与写作能力，能完成规范的英文表达",
                 "学术词汇、长难句、篇章结构与学术写作规范",
                 "面向文献阅读、学术论文与国际交流场景",
                 "以真实学术语料为教材，逐句精讲精练"),
    "艺术设计": ("掌握造型、色彩与版式设计的基本原理，能完成基础视觉作品",
                 "构成基础、色彩理论、字体与版式设计",
                 "面向平面设计、UI 设计与品牌视觉场景",
                 "以项目制作业代替考试，作品集导向"),
    "体育健康": ("掌握科学锻炼与运动防护方法，养成终身体育的健康习惯",
                 "体能训练、专项技能、运动损伤预防与营养知识",
                 "面向体质健康测评与日常运动指导场景",
                 "分项教学加运动处方制定，注重个体差异"),
    "中国历史": ("了解中国历史发展脉络与重要事件，培养历史思维与文化认同",
                 "古代文明、王朝更迭、近现代变革与文化遗产",
                 "面向文化传播、历史教育与社会治理场景",
                 "文献研读与实地考察相结合，史论并重"),
    "哲学思想": ("理解中西方哲学的基本问题与主要流派，培养批判性思考能力",
                 "本体论、认识论、伦理学与逻辑思维",
                 "面向公共议题讨论、伦理决策与学术思辨场景",
                 "以经典文本精读与课堂辩论为主要教学形式"),
}
# 后缀定位句：同一主题的 10 门课由此区分课程定位
SUFFIX_FLAVOR = {
    "导论": "本课程定位为入门导论，侧重整体图景与基本概念，为后续深入学习打基础。",
    "基础": "本课程定位为基础课，系统讲授核心知识，注重概念理解与基础训练。",
    "原理": "本课程聚焦核心原理，强调理论推导与机制理解，兼顾工程直觉。",
    "应用": "本课程突出应用导向，以案例与项目串联知识点，训练解决实际问题的能力。",
    "实践": "本课程以实践为主，通过实验与项目任务巩固理论，培养动手能力。",
    "进阶": "本课程为进阶课程，在基础之上深化理论并引入前沿进展，适合高年级选修。",
    "专题": "本课程以专题形式组织，围绕若干热点问题深入研讨，鼓励批判性阅读。",
    "前沿": "本课程追踪领域前沿动态，结合最新研究成果讲解发展趋势，开拓学术视野。",
    "概论": "本课程为概论性质，覆盖面广、深度适中，帮助建立学科整体认知。",
    "方法": "本课程以方法论为主线，讲授常用分析工具与研究范式，强调可迁移能力。",
}
# 各类别课程的学时安排（总/理论/实验，信息性字段，用于大纲正文补足长度与差异化）
CATEGORY_HOURS = {
    "公共基础": ("48", "32", "16"),
    "专业基础": ("56", "40", "16"),
    "专业核心": ("64", "40", "24"),
    "通识选修": ("32", "28", "4"),
    "实践": ("32", "8", "24"),
}

SURNAMES = list("张王李赵刘陈杨黄周吴徐孙马朱胡郭何高林罗郑梁谢宋唐许韩冯邓曹彭曾肖田董袁潘蒋蔡余杜叶程苏魏吕丁任沈姚卢姜崔钟谭陆汪范金石廖贾夏韦付方白邹孟熊秦邱江尹薛闫段雷侯龙史陶黎贺顾毛郝龚邵万钱严覃武戴莫孔向汤")
GIVEN_NAMES = ["伟", "芳", "娜", "敏", "静", "磊", "军", "洋", "勇", "艳", "杰", "娟", "涛", "明", "超", "秀兰", "霞", "平", "刚", "桂英",
               "建华", "文", "辉", "丽", "强", "欣", "宇", "鹏", "雪", "辰", "昊", "思远", "子墨", "若曦", "嘉懿", "雨桐", "俊杰", "雅静"]

# ===== 输出工具 =====
def write_tsv(filename, header, rows):
    os.makedirs(OUTPUT_DIR, exist_ok=True)
    with open(f"{OUTPUT_DIR}/{filename}", "w", encoding="utf-8", newline="") as f:
        f.write("\t".join(header) + "\n")
        for row in rows:
            f.write("\t".join(str(v) for v in row) + "\n")
    print(f"[write] {filename}: {len(rows)} rows")


def build_syllabus(name, topic, suffix, category):
    """按主题/后缀拼装差异化大纲正文（300~500 字，RAG 语料）。

    结构：开头定位 + 学习目标（主题句）+ 内容模块（主题句）+ 典型应用（主题句）
    + 课程特色（主题句）+ 后缀定位句 + 考核方式。同一主题的 10 门课共享主题句、
    由后缀句区分课程定位；不同主题间语义区分度大，供向量检索作推荐依据。
    """
    goal, modules, apps, feature = TOPIC_DETAILS[topic]
    total, theory, lab = CATEGORY_HOURS[category]
    return (f"本课程为《{name}》，属于{category}类课程，面向全校各专业开放。"
            f"课程学习目标：{goal}。"
            f"内容模块：{modules}。"
            f"典型应用：{apps}。"
            f"课程特色：{feature}。"
            f"课程总学时{total}，其中理论{theory}学时、实验/实践{lab}学时，面向全校相关专业开放修读。"
            f"通过本课程学习，学生能够掌握本领域的基本概念、核心方法与常用工具，"
            f"具备运用所学知识分析和解决实际问题的初步能力，并为后续专业课程奠定基础。"
            f"{SUFFIX_FLAVOR[suffix]}"
            f"考核方式：平时作业、课堂参与与期末考核相结合，成绩按百分制评定。")


def main():
    rng = random.Random(SEED)
    rows = {}

    # ===== 1. 院系 / 专业（与夹具同实体：id 1~4 / 1~9，INSERT IGNORE 下夹具行优先）=====
    rows["department"] = [list(d) for d in DEPARTMENTS]
    rows["major"] = [list(m) for m in MAJORS]

    # ===== 2. 学期（第 1 学期复用夹具 id 1，第 2~8 学期 102..108）=====
    rows["semester"] = [[SEM_ID[i]] + list(s) for i, s in enumerate(SEMESTERS, start=1)]

    # ===== 3. 教师（100，id 101~200、教师号 T101~T200，避开夹具 T001~T020）=====
    teachers = []
    for i in range(1, TEACHER_COUNT + 1):
        name = rng.choice(SURNAMES) + rng.choice(GIVEN_NAMES)
        gender = 1 if rng.random() < 0.6 else 2
        title = rng.choices(["教授", "副教授", "讲师", "助教"], weights=[15, 30, 40, 15])[0]
        dept = i % 4 + 1
        teachers.append((ID_BASE_TEACHER + i, f"T{ID_BASE_TEACHER + i:03d}", name, gender, title, dept,
                         f"138{rng.randint(10000000, 99999999)}",
                         f"t{i:03d}@hercules.edu.cn"))
    rows["teacher"] = teachers

    # ===== 4. 目录课程（150；学分分布均值精确 2.5，编码不撞演示夹具 101~405 段）=====
    # topics 元素为 (课程名, 主题, 后缀)，课程名 = 主题 + 后缀（如「计算机导论」），
    # 主题/后缀供差异化大纲（syllabus_text，RAG 语料）使用
    topics = [(t + s, t, s) for t in COURSE_TOPICS for s in COURSE_SUFFIXES]
    rng.shuffle(topics)
    credits = []
    for _ in range(COURSE_COUNT):
        credits.append(rng.choices(CREDIT_VALUES, weights=CREDIT_WEIGHTS)[0])
    # 微调使合计 = 375（均值 2.5）
    target = int(round(COURSE_COUNT * 2.5))
    delta = target - sum(credits)
    while abs(delta) > 1e-9:
        idx = rng.randrange(COURSE_COUNT)
        step = 0.5 if delta > 0 else -0.5
        nv = credits[idx] + step
        if nv in CREDIT_VALUES:
            credits[idx] = nv
            delta -= step
    assert abs(sum(credits) - target) < 1e-9, f"学分合计 {sum(credits)} != {target}"

    courses = []
    for i in range(1, COURSE_COUNT + 1):
        cid = ID_BASE_COURSE + i                 # 目录 id 自 1001 起，避开夹具 1~50
        prefix = PREFIX_CYCLE[(i - 1) % len(PREFIX_CYCLE)]
        dept, category = COURSE_PREFIX_DEPT[prefix]
        code = f"{prefix}{1000 + i}"             # 编码与 id 同段，便于辨认
        name, topic, suffix = topics[i - 1]
        # 先修 DAG：前 105 门无先修（基础课池足够大，保证大一可选池 ≈ 105×容量 ≥ 多数学生选课需求），
        # 106~135 门需 1 门基础先修，136~150 门需 1~2 门基础/进阶先修
        prereqs = []
        if 106 <= i <= 135:
            pool = list(range(1, 106))
            prereqs = rng.sample(pool, 1)
        elif i >= 136:
            pool = list(range(1, min(i, 136)))
            prereqs = rng.sample(pool, rng.randint(1, 2))
        syllabus = build_syllabus(name, topic, suffix, category)
        courses.append((cid, code, name, credits[i - 1], category, dept,
                        "[" + ",".join(str(ID_BASE_COURSE + p) for p in prereqs) + "]",
                        f"/syllabus/{code}.pdf", syllabus, 1, "2026-09-01 09:00:00"))
    lengths = [len(c[8]) for c in courses]
    assert min(lengths) >= 300 and max(lengths) <= 500, \
        f"大纲长度越界: min={min(lengths)} max={max(lengths)}（约定 300~500 字）"
    rows["course"] = courses
    print(f"[stats] 课程学分合计={sum(credits)} 均值={sum(credits) / COURSE_COUNT:.2f} | "
          f"大纲长度 min={min(lengths)} max={max(lengths)} 均={sum(lengths) / len(lengths):.0f}")

    # ===== 5. 学生（2000；学号跳过保留号 20240001~20240004）=====
    students = []
    sid = 1
    for grade in GRADE_YEARS:
        seq = 1
        for _ in range(STUDENTS_PER_GRADE):
            while True:  # 跳过保留学号
                sno = grade * 10000 + seq
                seq += 1
                if sno not in RESERVED_STUDENT_NOS:
                    break
            name = rng.choice(SURNAMES) + rng.choice(GIVEN_NAMES)
            gender = 1 if rng.random() < 0.55 else 2
            major = rng.randint(1, 9)
            cls = f"班{str(grade)[2:]}{major:02d}"
            students.append((ID_BASE_STUDENT + sid, sno, name, gender, major,
                             str(grade), cls, str(grade), 1))
            sid += 1
    rows["student"] = students
    student_nos = [s[1] for s in students]
    assert len(set(student_nos)) == STUDENT_COUNT

    # ===== 6. 开课班次（每学期 170：150 门第 1 班次 + 20 门热门课第 2 班次；id 自 10000 起，避开夹具 1~50）=====
    offerings = []
    offering_map = {}   # (semester_id, course_id, section_no) -> offering_id
    oid = ID_BASE_OFFERING
    # 热门课：确定性挑 20 门（id 较大者，模拟「高年级/高需求」）
    hot_courses = list(range(COURSE_COUNT - SECOND_SECTION_COUNT + 1, COURSE_COUNT + 1))
    for s in range(1, SEMESTER_COUNT + 1):
        # 容量：85 对「互补对」构造均值精确 120（如 (60,180)、(100,140)，每对和 240）
        pair_pool = [(60, 180), (70, 170), (80, 160), (90, 150), (100, 140), (110, 130)]
        pairs = [rng.choice(pair_pool) for _ in range(85)]
        caps = [v for p in pairs for v in p]
        rng.shuffle(caps)
        assert len(caps) == 170 and sum(caps) == 170 * 120
        assert all(CAPACITY_MIN <= c <= CAPACITY_MAX for c in caps)

        # 教师 × 时段槽位池（100 × 25），无放回抽样 → 同学期无教师超排、无槽位冲突
        slots = list(range(100 * 25))
        rng.shuffle(slots)
        used = 0
        sections_this_semester = []
        for c in range(1, COURSE_COUNT + 1):
            sections_this_semester.append((c, 1))
            if c in hot_courses:
                sections_this_semester.append((c, 2))
        assert len(sections_this_semester) == 170
        for (course_idx, section_no) in sections_this_semester:
            slot_idx = slots[used]          # 0..2499：day = idx//5+1, block = idx%5, teacher = idx//25+1
            used += 1
            day = slot_idx // 5 % 5 + 1
            block = slot_idx % 5
            teacher_id = ID_BASE_TEACHER + slot_idx // 25 + 1   # 101..200，与 t_teacher 行一一对应
            sec = SECTION_BLOCKS[block]
            offerings.append((oid, ID_BASE_COURSE + course_idx, SEM_ID[s], teacher_id,
                              section_no, caps[used - 1], 0,
                              '{"day":%d,"sections":[%d,%d]}' % (day, sec[0], sec[1]),
                              f"教学楼{chr(65 + (oid - 1) % 26)}{(oid - 1) % 100 + 1:02d}室", 1,
                              "2026-09-01 09:00:00"))
            offering_map[(SEM_ID[s], ID_BASE_COURSE + course_idx, section_no)] = oid
            oid += 1

    # ===== 7. 选课记录（先修自洽 + 25 学分上限 + 无时间冲突 + 容量感知）=====
    enrollments = []
    eid = 1
    enrolled_by_offering = {o[0]: 0 for o in offerings}
    offering_remaining = {o[0]: o[5] for o in offerings}   # 剩余容量：选满的班次不再可选
    student_taken = {s[0]: set() for s in students}   # 学生 → 已修目录 id（跨学期累计）
    stats_courses, stats_credits, stats_conflicts = 0, 0, 0
    # 外层按学期、内层打乱学生顺序：容量感知的贪心对「谁先谁后」敏感，
    # 打乱顺序使满员压力均匀分布（避免按学号顺序时后段学生整学期无课可选）
    for s in range(1, SEMESTER_COUNT + 1):
        order = list(students)
        rng.shuffle(order)
        for student_id, sno, sname, gender, major, grade, cls, eyear, status in order:
            taken = student_taken[student_id]
            # 候选：未修过 且 先修 ⊆ 已修 且 本班次未选满
            candidates = [c for c in courses
                          if c[0] not in taken
                          and all(p in taken for p in _parse_ids(c[6]))
                          and offering_remaining[offering_map[(SEM_ID[s], c[0], 1)]] > 0]
            rng.shuffle(candidates)
            picked = []                 # (course_id, credit, day, block)
            occupied = set()            # day*10+block
            credits_sum = 0.0
            target_count = rng.randint(*COURSES_PER_STUDENT)
            for c in candidates:
                if len(picked) >= target_count or credits_sum >= CREDIT_CAP - 0.99:
                    break
                offering_id = offering_map[(SEM_ID[s], c[0], 1)]
                day_block = _offering_day_block(offerings, offering_id)
                if day_block in occupied:
                    stats_conflicts += 1
                    continue            # 时间冲突：换下一门候选
                if credits_sum + c[3] > CREDIT_CAP:
                    continue
                picked.append(c)
                occupied.add(day_block)
                credits_sum += c[3]
            # 先修自洽检查（生成期断言）
            for c in picked:
                assert all(p in taken for p in _parse_ids(c[6])), "先修不满足"
            for c in picked:
                offering_id = offering_map[(SEM_ID[s], c[0], 1)]
                enrollments.append((eid, sno, offering_id, 1, _ts(s, rng), _ts(s, rng)))
                eid += 1
                enrolled_by_offering[offering_id] += 1
                offering_remaining[offering_id] -= 1
                student_taken[student_id].add(c[0])
            stats_courses += len(picked)
            stats_credits += credits_sum

    # ===== 8. 回填 enrolled（= 引用行数，恒 ≤ 容量；超容量的班次在校验中报错）=====
    offerings_final = []
    violations = 0
    for o in offerings:
        oid_, cid, s, tid, sec, cap, _enrolled, sch, loc, st, ut = o
        cnt = enrolled_by_offering[oid_]
        if cnt > cap:
            violations += 1
        offerings_final.append((oid_, cid, s, tid, sec, cap, cnt, sch, loc, st, ut))
    rows["course_offering"] = offerings_final
    rows["enrollment"] = enrollments

    # ===== 9. 写出 =====
    write_tsv("department.tsv", ["id", "dept_code", "dept_name"], rows["department"])
    write_tsv("major.tsv", ["id", "major_code", "major_name", "department_id", "credit_requirement"], rows["major"])
    write_tsv("semester.tsv", ["id", "semester_code", "semester_name", "year_label", "term_no",
                               "start_date", "end_date", "enroll_start", "enroll_end"], rows["semester"])
    write_tsv("teacher.tsv", ["id", "teacher_no", "name", "gender", "title", "department_id", "phone", "email"],
              rows["teacher"])
    write_tsv("student.tsv", ["id", "student_no", "name", "gender", "major_id", "grade", "class_name",
                              "enroll_year", "status"], rows["student"])
    write_tsv("course.tsv", ["id", "course_code", "course_name", "credit", "category", "department_id",
                             "prerequisites_json", "syllabus_url", "syllabus_text", "status", "update_time"],
              rows["course"])
    write_tsv("course_offering.tsv", ["id", "course_id", "semester_id", "teacher_id", "section_no", "capacity",
                                      "enrolled", "schedule_json", "location", "status", "update_time"],
              rows["course_offering"])
    write_tsv("enrollment.tsv", ["id", "student_id", "offering_id", "status", "create_time", "update_time"],
              rows["enrollment"])

    # ===== 10. 不变量校验报告 =====
    print("\n===== 校验报告 =====")
    print(f"学生 {len(rows['student'])}，教师 {len(rows['teacher'])}，目录课 {len(rows['course'])}，"
          f"班次 {len(rows['course_offering'])}，选课 {len(rows['enrollment'])}")
    per_semester = {}
    for o in rows["course_offering"]:
        per_semester.setdefault(o[2], []).append(o)
    min_supply = None
    for s, os_ in sorted(per_semester.items()):
        cap_sum = sum(o[5] for o in os_)
        supply = sum(o[5] * _credit_of(rows["course"], o[1]) for o in os_)
        assert len(os_) == 170 and cap_sum == 170 * 120, f"学期{s} 班次/容量异常"
        if min_supply is None or supply < min_supply:
            min_supply = supply
        print(f"学期{s if s <= 100 else s - 100}: 班次 {len(os_)}，容量合计 {cap_sum}，供给(容量×学分) {supply:.0f}")
    assert min_supply is not None and min_supply >= 50000, f"供给不足: {min_supply}"
    over = sum(1 for o in rows["course_offering"] if o[6] > o[5])
    print(f"enrolled>capacity 的班次数: {over}（应为 0）")
    assert over == 0
    print(f"每生每学期平均选课 {stats_courses / (STUDENT_COUNT * SEMESTER_COUNT):.2f} 门，"
          f"平均学分 {stats_credits / (STUDENT_COUNT * SEMESTER_COUNT):.2f}（≤25）")
    print(f"时间冲突换课次数（生成期规避）: {stats_conflicts}")
    # 引用完整性：班次→课程/学期/教师、选课→班次/学号 必须全部命中（无悬空引用）
    course_ids = {c[0] for c in rows["course"]}
    teacher_ids = {t[0] for t in rows["teacher"]}
    sem_ids = {r[0] for r in rows["semester"]}
    offering_ids = {o[0] for o in rows["course_offering"]}
    student_nos = {s[1] for s in rows["student"]}
    dangling_off = [o[0] for o in rows["course_offering"]
                    if o[1] not in course_ids or o[2] not in sem_ids or o[3] not in teacher_ids]
    dangling_enr = [e[0] for e in rows["enrollment"] if e[2] not in offering_ids or e[1] not in student_nos]
    print(f"悬空引用（班次→课程/学期/教师、选课→班次/学号）: {len(dangling_off) + len(dangling_enr)}（应为 0）")
    assert not dangling_off and not dangling_enr
    print("校验通过：学分均值 2.5、每学期容量均值 120、供给≥50000、enrolled≤容量、先修自洽、25 学分上限、无悬空引用")


# ===== 辅助函数 =====
def _parse_ids(json_list):
    """解析 '[1,2]' → [1, 2]（无引号）。"""
    s = json_list.strip()
    if s in ("[]", ""):
        return []
    return [int(x) for x in s[1:-1].split(",")]


def _offering_day_block(offerings, offering_id):
    """由班次 schedule_json 反推 (day, block) 用于学生时间冲突判定。"""
    for o in offerings:
        if o[0] == offering_id:
            sch = o[7]
            day = int(sch.split('"day":')[1].split(",")[0])
            secs = sch.split('"sections":[')[1].split("]")[0].split(",")
            return day * 10 + int(secs[0])
    raise KeyError(offering_id)


def _credit_of(courses, course_id):
    for c in courses:
        if c[0] == course_id:
            return c[3]
    raise KeyError(course_id)


def _ts(semester_id, rng):
    """学期内选课窗口中的随机时间戳（create/update_time）。"""
    enroll_start = SEMESTERS[semester_id - 1][6]
    start = datetime.strptime(enroll_start, "%Y-%m-%d %H:%M:%S")
    minutes = rng.randint(0, 60 * 24 * 40)   # 窗口前 40 天内的随机时刻
    return (start + timedelta(minutes=minutes)).strftime("%Y-%m-%d %H:%M:%S")


if __name__ == "__main__":
    main()

