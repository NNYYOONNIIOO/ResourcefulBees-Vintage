"""Offline checks of the Apiary tooltip witness; no instance is created."""
from pathlib import Path
import runpy
import unittest

RUN = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
VALID = ('rb-apiary-zh-hover-v1\n'
         '01-zh-coal.png\t煤炭蜜蜂\t蜂箱刻数：177\t剩余刻数：11823\n'
         '02-zh-legacy-ffd.png\t蜜蜂\t蜂箱刻数：214\t剩余刻数：11786\n'
         '03-zh-nickname.png\tCoal Bee\t蜂箱刻数：251\t剩余刻数：11749\n')


class ApiaryWitnessTest(unittest.TestCase):
    def test_realistic_rows_are_accepted(self):
        self.assertEqual(len(RUN['zh_rows'](VALID.encode())), 3)

    def test_lost_arguments_translated_nicknames_and_wrong_counts_are_rejected(self):
        for old, broken in [('蜂箱刻数：177', '蜂箱刻数'), ('Coal Bee', '煤炭蜜蜂'), ('剩余刻数：11823', '剩余刻数：11822'),
                            ('02-zh-legacy-ffd.png', '01-zh-coal.png'), ('\n03-', '\n03-misbound-')]:
            with self.subTest(old=old, broken=broken), self.assertRaises(ValueError):
                RUN['zh_rows'](VALID.replace(old, broken, 1).encode())

    def test_rejects_partial_witness(self):
        with self.assertRaises(ValueError):
            RUN['zh_rows'](VALID.rsplit('\n', 2)[0].encode())


class ApiaryItemWitnessTest(unittest.TestCase):
    WITNESS = ('rb-apiary-item-hover-v1\n'
               'tier1-empty\t已住蜂数：0\t最大蜜蜂数：8\t蜂巢时间修正：-20%\n'
               'tier2-empty\t已住蜂数：0\t最大蜜蜂数：12\t蜂巢时间修正：-30%\n'
               'tier3-empty\t已住蜂数：0\t最大蜜蜂数：16\t蜂巢时间修正：-40%\n'
               'tier4-empty\t已住蜂数：0\t最大蜜蜂数：20\t蜂巢时间修正：-50%\n'
               'tier1-picked\t已住蜂数：1\t最大蜜蜂数：8\t蜂巢时间修正：-20%\n')

    def test_five_typed_rows_in_order(self):
        self.assertEqual(self.WITNESS.splitlines()[1:], RUN['item_rows'](self.WITNESS.encode()))

    def test_missing_nbt_and_wrong_tier_are_rejected(self):
        for old, new in [('已住蜂数：1', '已住蜂数：0'), ('最大蜜蜂数：16', '最大蜜蜂数：12'),
                         ('蜂巢时间修正：-50%', '蜂巢时间修正：-50%%'), ('tier4-empty', 'tier3-empty')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                RUN['item_rows'](self.WITNESS.replace(old, new).encode())
        with self.assertRaises(ValueError):
            RUN['item_rows'](('\n'.join(self.WITNESS.splitlines()[:-1]) + '\n').encode())


    def test_requires_one_matching_jvm_exit_witness(self):
        accepted = 'Private child PID: 1337\r\nPrivate child exit: 0\r\n'
        self.assertTrue(RUN['child_exited'](0, accepted))
        for status, text in ((0, accepted * 2), (0, accepted.replace('exit: 0','exit: 1')),
                             (None, accepted), (259, accepted.replace('exit: 0','exit: 259')), (0,'')):
            with self.subTest(status=status, text=text):
                self.assertFalse(RUN['child_exited'](status, text))


if __name__ == '__main__':
    unittest.main()
